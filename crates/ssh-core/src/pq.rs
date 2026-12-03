//! `ssh-mldsa44-ed25519`: OpenSSH's post-quantum user key.
//!
//! A composite of ML-DSA-44 and Ed25519 in which both halves sign the same
//! message and a server accepts only if both verify, so a forger has to break
//! the lattice scheme *and* the curve. OpenSSH 10.6 turned it on by default.
//!
//! This follows OpenSSH's `ssh-mldsa-eddsa.c` (draft-miller-sshm-mldsa44-
//! ed25519-composite-sigs, built on draft-ietf-lamps-pq-composite-sigs) byte for
//! byte, because the only test of a signature scheme that matters is whether
//! sshd takes it:
//!
//! - public key: ML-DSA-44 public key (1312) ‖ Ed25519 public key (32)
//! - private key: ML-DSA seed ξ (32) ‖ Ed25519 seed (32), the same 64 bytes
//!   `ssh-keygen` writes, so a key moves between the two in either direction
//! - signature: ML-DSA-44 (2420) ‖ Ed25519 (64), both over
//!   `M' = Prefix ‖ Label ‖ len(ctx) ‖ ctx ‖ SHA-512(message)` with an empty
//!   ctx, and ML-DSA additionally given the label as its own context string.

use ml_dsa::{EncodedVerifyingKey, ExpandedSigningKey, MlDsa44, Signature, VerifyingKey, B32};
use ring::rand::SecureRandom;
use ring::signature::{Ed25519KeyPair, KeyPair, UnparsedPublicKey, ED25519};
use russh::keys::ssh_key::private::{KeypairData, OpaqueKeypair};
use russh::keys::ssh_key::public::{KeyData, OpaquePublicKey};
use russh::keys::ssh_key::{Algorithm, AlgorithmName, PrivateKey, PublicKey};
use sha2::{Digest, Sha512};

use crate::SshError;

/// The key type and signature algorithm name, one and the same here.
pub const ALGORITHM: &str = "ssh-mldsa44-ed25519";

const PREFIX: &[u8] = b"CompositeAlgorithmSignatures2025";
const LABEL: &[u8] = b"COMPSIG-MLDSA44-Ed25519-SHA512";

const MLDSA_PUBLIC: usize = 1312;
const MLDSA_SIGNATURE: usize = 2420;
const SEED: usize = 32;
pub const PUBLIC_LEN: usize = MLDSA_PUBLIC + 32;
pub const PRIVATE_LEN: usize = 2 * SEED;
pub const SIGNATURE_LEN: usize = MLDSA_SIGNATURE + 64;

/// A hybrid key ready to sign: both halves expanded once, since ML-DSA's
/// expansion is the slow part and a login signs at least once.
pub struct HybridKey {
    mldsa: ExpandedSigningKey<MlDsa44>,
    ed25519: Ed25519KeyPair,
    public: Vec<u8>,
}

impl std::fmt::Debug for HybridKey {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("HybridKey")
    }
}

/// The algorithm as the key library names it.
pub fn algorithm() -> Algorithm {
    Algorithm::Other(AlgorithmName::new(ALGORITHM).expect("the vendored ssh-key names ssh-mldsa44-ed25519"))
}

/// Whether a parsed key is one of these.
pub fn is_hybrid(algorithm: &Algorithm) -> bool {
    algorithm.as_str() == ALGORITHM
}

fn random<const N: usize>() -> Result<[u8; N], SshError> {
    let mut out = [0u8; N];
    ring::rand::SystemRandom::new()
        .fill(&mut out)
        .map_err(|_| SshError::Other("the system random number generator failed".into()))?;
    Ok(out)
}

/// `M'`, which both halves sign instead of the message itself.
fn representative(message: &[u8]) -> Vec<u8> {
    let mut m = Vec::with_capacity(PREFIX.len() + LABEL.len() + 1 + 64);
    m.extend_from_slice(PREFIX);
    m.extend_from_slice(LABEL);
    m.push(0); // an empty context string: SSH never sets one
    m.extend_from_slice(&Sha512::digest(message));
    m
}

impl HybridKey {
    /// Fresh private key material: two independent 32-byte seeds.
    pub fn new_seed() -> Result<[u8; PRIVATE_LEN], SshError> {
        random::<PRIVATE_LEN>()
    }

    /// From the 64 bytes OpenSSH keeps as the private key.
    pub fn from_seed(seed: &[u8]) -> Result<Self, SshError> {
        if seed.len() != PRIVATE_LEN {
            return Err(SshError::InvalidKey(format!("an {ALGORITHM} private key is {PRIVATE_LEN} bytes, not {}", seed.len())));
        }
        let xi = B32::try_from(&seed[..SEED]).expect("length checked");
        let mldsa = ExpandedSigningKey::<MlDsa44>::from_seed(&xi);
        let ed25519 = Ed25519KeyPair::from_seed_unchecked(&seed[SEED..])
            .map_err(|_| SshError::InvalidKey("the Ed25519 half of the key is unusable".into()))?;
        let mut public = Vec::with_capacity(PUBLIC_LEN);
        public.extend_from_slice(&mldsa.verifying_key().encode());
        public.extend_from_slice(ed25519.public_key().as_ref());
        Ok(Self { mldsa, ed25519, public })
    }

    /// From a key parsed out of an OpenSSH private key file, which carries the
    /// public half alongside; a file whose two halves disagree is refused here
    /// rather than signing with a key the server has never seen.
    pub fn from_private_key(key: &PrivateKey) -> Result<Self, SshError> {
        let KeypairData::Other(pair) = key.key_data() else {
            return Err(SshError::InvalidKey(format!("not an {ALGORITHM} key")));
        };
        let hybrid = Self::from_seed(pair.private.as_ref())?;
        if pair.public.as_ref() != hybrid.public.as_slice() {
            return Err(SshError::InvalidKey("the key file's public and private halves do not match".into()));
        }
        Ok(hybrid)
    }

    /// The 1344-byte composite public key.
    pub fn public_bytes(&self) -> &[u8] {
        &self.public
    }

    pub fn public_key(&self, comment: &str) -> PublicKey {
        PublicKey::new(KeyData::Other(OpaquePublicKey::new(self.public.clone(), algorithm())), comment)
    }

    /// As an ssh-key private key, for writing out in OpenSSH's format.
    pub fn to_private_key(&self, seed: &[u8], comment: &str) -> Result<PrivateKey, SshError> {
        let pair = OpaqueKeypair::new(seed.to_vec(), OpaquePublicKey::new(self.public.clone(), algorithm()));
        PrivateKey::new(KeypairData::Other(pair), comment).map_err(|e| SshError::InvalidKey(e.to_string()))
    }

    /// The raw composite signature, ML-DSA then Ed25519.
    pub fn sign_raw(&self, message: &[u8]) -> Result<Vec<u8>, SshError> {
        let m = representative(message);
        // ML-DSA.Sign (FIPS 204 Algorithm 2), hedged: M' gets the pure-mode
        // domain separator and the context string before Sign_internal, and
        // fresh randomness every time as OpenSSH does.
        let mut rnd = random::<32>()?;
        let mldsa = self.mldsa.sign_internal(&[&[0u8, LABEL.len() as u8], LABEL, &m], &B32::from(rnd));
        rnd.fill(0);
        let mut out = Vec::with_capacity(SIGNATURE_LEN);
        out.extend_from_slice(&mldsa.encode());
        out.extend_from_slice(self.ed25519.sign(&m).as_ref());
        Ok(out)
    }

    /// The SSH signature blob: `string algorithm, string signature`.
    pub fn sign(&self, message: &[u8]) -> Result<Vec<u8>, SshError> {
        let raw = self.sign_raw(message)?;
        let mut blob = Vec::with_capacity(4 + ALGORITHM.len() + 4 + raw.len());
        blob.extend_from_slice(&(ALGORITHM.len() as u32).to_be_bytes());
        blob.extend_from_slice(ALGORITHM.as_bytes());
        blob.extend_from_slice(&(raw.len() as u32).to_be_bytes());
        blob.extend_from_slice(&raw);
        Ok(blob)
    }
}

/// Check a raw composite signature, as sshd would. Only the tests need this,
/// but it is the other half of the definition and belongs next to it.
pub fn verify(public: &[u8], message: &[u8], signature: &[u8]) -> bool {
    if public.len() != PUBLIC_LEN || signature.len() != SIGNATURE_LEN {
        return false;
    }
    let m = representative(message);
    let Ok(encoded) = EncodedVerifyingKey::<MlDsa44>::try_from(&public[..MLDSA_PUBLIC]) else { return false };
    let vk = VerifyingKey::<MlDsa44>::decode(&encoded);
    let Ok(sig) = Signature::<MlDsa44>::try_from(&signature[..MLDSA_SIGNATURE]) else { return false };
    vk.verify_with_context(&m, LABEL, &sig)
        && UnparsedPublicKey::new(&ED25519, &public[MLDSA_PUBLIC..]).verify(&m, &signature[MLDSA_SIGNATURE..]).is_ok()
}

/// Signs logins with a hybrid key held in memory. It goes through the same
/// door as the keystore and security keys, because russh's own signing knows
/// nothing about this algorithm.
#[derive(Debug)]
pub struct HybridSigner {
    key: HybridKey,
    line: String,
}

impl HybridSigner {
    pub fn new(key: HybridKey, comment: &str) -> Result<Self, SshError> {
        let line = key.public_key(comment).to_openssh().map_err(|e| SshError::InvalidKey(e.to_string()))?;
        Ok(Self { key, line })
    }
}

impl crate::ExternalSigner for HybridSigner {
    fn public_key(&self) -> String {
        self.line.clone()
    }

    fn sign(&self, data: &[u8]) -> Result<Vec<u8>, String> {
        self.key.sign(data).map_err(|e| e.to_string())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    impl HybridKey {
        fn generate() -> Result<Self, SshError> {
            Self::from_seed(&Self::new_seed()?)
        }
    }

    /// Made with OpenSSH 10.6p1: `ssh-keygen -t mldsa44-ed25519 -N '' -C reference`.
    /// A key from the real implementation is the only proof the halves are in
    /// the right order and the seeds expand the same way.
    const OPENSSH_KEY: &str = include_str!("../tests/data/mldsa44-ed25519");
    const OPENSSH_PUB: &str = include_str!("../tests/data/mldsa44-ed25519.pub");

    #[test]
    fn a_key_from_ssh_keygen_expands_to_its_own_public_key() {
        let key = russh::keys::decode_secret_key(OPENSSH_KEY, None).unwrap();
        assert!(is_hybrid(&key.algorithm()));
        let hybrid = HybridKey::from_private_key(&key).unwrap();
        let line = hybrid.public_key("reference").to_openssh().unwrap();
        assert_eq!(line, OPENSSH_PUB.trim());
    }

    #[test]
    fn signatures_verify_and_tampering_is_caught() {
        let key = HybridKey::generate().unwrap();
        let sig = key.sign_raw(b"to be signed").unwrap();
        assert_eq!(sig.len(), SIGNATURE_LEN);
        assert!(verify(key.public_bytes(), b"to be signed", &sig));
        assert!(!verify(key.public_bytes(), b"to be signed!", &sig));
        // Either half failing must fail the whole: that is the point of a composite.
        let mut broken_mldsa = sig.clone();
        broken_mldsa[10] ^= 1;
        assert!(!verify(key.public_bytes(), b"to be signed", &broken_mldsa));
        let mut broken_ed = sig.clone();
        broken_ed[SIGNATURE_LEN - 5] ^= 1;
        assert!(!verify(key.public_bytes(), b"to be signed", &broken_ed));
    }

    #[test]
    fn a_mismatched_key_file_is_refused() {
        let a = HybridKey::generate().unwrap();
        let b = HybridKey::generate().unwrap();
        let pair = OpaqueKeypair::new(vec![7u8; PRIVATE_LEN], OpaquePublicKey::new(a.public_bytes().to_vec(), algorithm()));
        let key = PrivateKey::new(KeypairData::Other(pair), "x").unwrap();
        assert!(HybridKey::from_private_key(&key).is_err());
        assert_ne!(a.public_bytes(), b.public_bytes());
    }
}
