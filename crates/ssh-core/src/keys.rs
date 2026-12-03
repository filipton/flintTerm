//! Key generation and inspection.

use russh::keys::ssh_key::private::RsaKeypair;
use russh::keys::ssh_key::{Algorithm, EcdsaCurve, LineEnding, PrivateKey};
use russh::keys::HashAlg;

use crate::SshError;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum KeyAlgorithm {
    Ed25519,
    EcdsaP256,
    EcdsaP384,
    EcdsaP521,
    Rsa2048,
    Rsa3072,
    Rsa4096,
    /// `ssh-mldsa44-ed25519`, post-quantum; needs OpenSSH 10.6 on the server.
    MlDsa44Ed25519,
}

#[derive(Debug, Clone)]
pub struct GeneratedKey {
    /// OpenSSH private key PEM (optionally passphrase-encrypted).
    pub private_key: String,
    /// `ssh-ed25519 AAAA... comment` line.
    pub public_key: String,
    pub fingerprint: String,
}

pub fn generate(alg: KeyAlgorithm, comment: &str, passphrase: Option<&str>) -> Result<GeneratedKey, SshError> {
    let mut rng = russh::keys::key::safe_rng();
    let algorithm = match alg {
        KeyAlgorithm::Ed25519 => Algorithm::Ed25519,
        KeyAlgorithm::EcdsaP256 => Algorithm::Ecdsa { curve: EcdsaCurve::NistP256 },
        KeyAlgorithm::EcdsaP384 => Algorithm::Ecdsa { curve: EcdsaCurve::NistP384 },
        KeyAlgorithm::EcdsaP521 => Algorithm::Ecdsa { curve: EcdsaCurve::NistP521 },
        KeyAlgorithm::Rsa2048 | KeyAlgorithm::Rsa3072 | KeyAlgorithm::Rsa4096 => Algorithm::Rsa { hash: None },
        KeyAlgorithm::MlDsa44Ed25519 => crate::pq::algorithm(),
    };
    let rsa_bits = match alg {
        KeyAlgorithm::Rsa2048 => Some(2048),
        KeyAlgorithm::Rsa3072 => Some(3072),
        KeyAlgorithm::Rsa4096 => Some(4096),
        _ => None,
    };
    let mut key = if alg == KeyAlgorithm::MlDsa44Ed25519 {
        // The key library cannot make one of these, only store it.
        let mut seed = crate::pq::HybridKey::new_seed()?;
        let key = crate::pq::HybridKey::from_seed(&seed).and_then(|k| k.to_private_key(&seed, comment));
        seed.fill(0);
        key?
    } else if let Some(bits) = rsa_bits {
        RsaKeypair::random(&mut rng, bits).map(PrivateKey::from).map_err(|e| SshError::InvalidKey(e.to_string()))?
    } else {
        PrivateKey::random(&mut rng, algorithm).map_err(|e| SshError::InvalidKey(e.to_string()))?
    };
    if !comment.is_empty() {
        key.set_comment(comment);
    }
    let public_key = key.public_key().to_openssh().map_err(|e| SshError::InvalidKey(e.to_string()))?;
    let fingerprint = key.fingerprint(HashAlg::Sha256).to_string();
    let private = match passphrase.filter(|p| !p.is_empty()) {
        Some(p) => key.encrypt(&mut rng, p).map_err(|e| SshError::InvalidKey(e.to_string()))?,
        None => key,
    };
    let private_key = private.to_openssh(LineEnding::LF).map_err(|e| SshError::InvalidKey(e.to_string()))?;
    Ok(GeneratedKey { private_key: private_key.to_string(), public_key, fingerprint })
}

/// Parse a private key (OpenSSH, PKCS#8 or PEM) and report its public half.
pub fn inspect(private_key: &str, passphrase: Option<&str>) -> Result<GeneratedKey, SshError> {
    let key = russh::keys::decode_secret_key(private_key, passphrase)?;
    // Anything ssh-key does not know arrives as an opaque blob and would be
    // "imported" without a word; only the one opaque type that can sign is kept.
    if let russh::keys::ssh_key::private::KeypairData::Other(_) = key.key_data() {
        if !crate::pq::is_hybrid(&key.algorithm()) {
            return Err(SshError::InvalidKey(format!("{} keys are not supported", key.algorithm())));
        }
        crate::pq::HybridKey::from_private_key(&key)?;
    }
    let public_key = key.public_key().to_openssh().map_err(|e| SshError::InvalidKey(e.to_string()))?;
    Ok(GeneratedKey {
        private_key: private_key.to_string(),
        public_key,
        fingerprint: key.fingerprint(HashAlg::Sha256).to_string(),
    })
}

/// A P-256 key's private scalar and public point (`0x04 ‖ X ‖ Y`), for
/// handing to Android's keystore, which takes nothing but P-256 and needs the
/// raw numbers to import a key. `None` for every other kind of key.
pub fn p256_parts(private_key: &str, passphrase: Option<&str>) -> Result<Option<(Vec<u8>, Vec<u8>)>, SshError> {
    use russh::keys::ssh_key::private::{EcdsaKeypair, KeypairData};
    let key = russh::keys::decode_secret_key(private_key, passphrase)?;
    Ok(match key.key_data() {
        KeypairData::Ecdsa(EcdsaKeypair::NistP256 { public, private }) => {
            Some((private.as_slice().to_vec(), public.as_bytes().to_vec()))
        }
        _ => None,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn roundtrip_ed25519() {
        let k = generate(KeyAlgorithm::Ed25519, "test@android", None).unwrap();
        assert!(k.public_key.starts_with("ssh-ed25519 "));
        assert!(k.private_key.contains("BEGIN OPENSSH PRIVATE KEY"));
        let i = inspect(&k.private_key, None).unwrap();
        assert_eq!(i.fingerprint, k.fingerprint);
    }

    #[test]
    fn every_offered_type_generates_what_it_says() {
        for (alg, prefix) in [
            (KeyAlgorithm::EcdsaP384, "ecdsa-sha2-nistp384 "),
            (KeyAlgorithm::EcdsaP521, "ecdsa-sha2-nistp521 "),
            (KeyAlgorithm::Rsa2048, "ssh-rsa "),
        ] {
            let k = generate(alg, "", None).unwrap();
            assert!(k.public_key.starts_with(prefix), "{alg:?}: {}", k.public_key);
            assert_eq!(inspect(&k.private_key, None).unwrap().fingerprint, k.fingerprint);
        }
        // The size is the one asked for, not the library's default.
        let k = russh::keys::decode_secret_key(&generate(KeyAlgorithm::Rsa2048, "", None).unwrap().private_key, None).unwrap();
        assert_eq!(k.key_data().rsa().unwrap().public().key_size(), 2048);
    }

    #[test]
    fn post_quantum_keys_generate_encrypt_and_read_back() {
        let k = generate(KeyAlgorithm::MlDsa44Ed25519, "pq@android", Some("secret")).unwrap();
        assert!(k.public_key.starts_with("ssh-mldsa44-ed25519 AAAA"), "{}", k.public_key);
        assert!(k.public_key.ends_with(" pq@android"));
        assert!(inspect(&k.private_key, None).is_err());
        let i = inspect(&k.private_key, Some("secret")).unwrap();
        assert_eq!(i.fingerprint, k.fingerprint);
        assert_eq!(i.public_key, k.public_key);
    }

    #[test]
    fn only_p256_keys_offer_their_parts() {
        let k = generate(KeyAlgorithm::EcdsaP256, "", Some("pw")).unwrap();
        let (scalar, point) = p256_parts(&k.private_key, Some("pw")).unwrap().unwrap();
        assert_eq!(scalar.len(), 32);
        assert_eq!((point.len(), point[0]), (65, 0x04));
        for alg in [KeyAlgorithm::Ed25519, KeyAlgorithm::EcdsaP384, KeyAlgorithm::MlDsa44Ed25519] {
            assert!(p256_parts(&generate(alg, "", None).unwrap().private_key, None).unwrap().is_none());
        }
    }

    #[test]
    fn encrypted_key_needs_passphrase() {
        let k = generate(KeyAlgorithm::Ed25519, "", Some("secret")).unwrap();
        assert!(inspect(&k.private_key, None).is_err());
        assert!(inspect(&k.private_key, Some("secret")).is_ok());
    }
}
