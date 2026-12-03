package dev.flint.term.ui

import dev.flint.term.R
import androidx.compose.ui.res.stringResource
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import dev.flint.term.core.p256Parts
import dev.flint.term.core.KeyInfo
import androidx.compose.ui.graphics.Color
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Nfc
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import dev.flint.term.App
import dev.flint.term.core.CertValidity
import dev.flint.term.core.CertificateInfo
import dev.flint.term.core.CoreException
import dev.flint.term.core.KeyAlgorithm
import dev.flint.term.core.generateKey
import dev.flint.term.core.inspectCertificate
import dev.flint.term.core.inspectKey
import dev.flint.term.data.HardwareKeys
import dev.flint.term.data.Identity
import dev.flint.term.security.KeyTransport
import dev.flint.term.security.SecurityKeyAlgorithm
import dev.flint.term.security.SecurityKeyIdentity
import dev.flint.term.security.SecurityKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeysScreen(nav: NavController) {
    val context = LocalContext.current
    val app = context.applicationContext as App
    val identities by app.store.identities.collectAsStateWithLifecycle()
    var showGenerate by remember { mutableStateOf(false) }
    var showAdd by remember { mutableStateOf(false) }
    var showSecurityKey by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf<String?>(null) }
    var detail by remember { mutableStateOf<Identity?>(null) }
    var installTarget by remember { mutableStateOf<Pair<dev.flint.term.data.Host, Identity>?>(null) }
    var pickHostFor by remember { mutableStateOf<Identity?>(null) }
    /** A file key whose move into the keystore is waiting on a yes. */
    var moveToKeystore by remember { mutableStateOf<Identity?>(null) }
    /** The key a certificate is being attached to, and the text so far. */
    var certFor by remember { mutableStateOf<Identity?>(null) }
    var certText by remember { mutableStateOf("") }
    val hosts by app.store.hosts.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    fun readFile(uri: android.net.Uri, into: (String) -> Unit) {
        scope.launch(Dispatchers.IO) {
            val text = runCatching { context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText() }.getOrNull()
            withContext(Dispatchers.Main) {
                if (text == null) Toast.makeText(context, context.getString(R.string.keysscreen_could_not_read_file), Toast.LENGTH_SHORT).show() else into(text)
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) readFile(uri) { importText = it }
    }
    val certPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) readFile(uri) { certText = it }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            AppHeader(
                title = stringResource(R.string.keysscreen_keys),
                // A top-level screen now, so no back arrow: the bottom bar is
                // how you got here and how you leave.
                onBack = null,
                actions = {
                    CommandPaletteButton()
                    IconButton(onClick = { picker.launch(arrayOf("*/*")) }) { Icon(Icons.Rounded.FileOpen, "Import") }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showAdd = true },
                icon = { Icon(Icons.Rounded.Add, null) },
                text = { Text(stringResource(R.string.keysscreen_add)) },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(20.dp),
            )
        },
    ) { padding ->
        LazyColumn(state = rememberScreenListState("keys"), modifier = Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 110.dp)) {
            // The other two halves of "what a host logs in with": who you are,
            // and which servers you have already agreed to trust.
            item {
                val accounts by app.store.accounts.collectAsStateWithLifecycle()
                val known by app.store.knownHosts.collectAsStateWithLifecycle()
                // Its own card, with air under it: without the gap it reads as
                // one long list where "Accounts" is a key.
                Group(modifier = Modifier.padding(top = 8.dp, bottom = 14.dp)) {
                    GroupRow(
                        title = stringResource(R.string.keysscreen_accounts),
                        subtitle = when (accounts.size) {
                            0 -> stringResource(R.string.keysscreen_a_username_and_key_that_hosts_can_share)
                            1 -> stringResource(R.string.keysscreen_1_login_shared_by_hosts)
                            else -> stringResource(R.string.keysscreen_logins_shared_by_hosts, accounts.size)
                        },
                        icon = Icons.Rounded.Person,
                        onClick = { nav.navigate(Routes.ACCOUNTS) },
                    )
                    RowDivider()
                    GroupRow(
                        title = stringResource(R.string.keysscreen_trusted_host_keys),
                        subtitle = if (known.isEmpty()) stringResource(R.string.keysscreen_none_yet) else stringResource(R.string.keysscreen_servers_view_copy_or_forget, known.size),
                        icon = Icons.Rounded.Dns,
                        iconTint = MaterialTheme.colorScheme.tertiary,
                        onClick = { nav.navigate(Routes.KNOWN_HOSTS) },
                    )
                }
            }
            if (identities.isEmpty()) {
                item {
                    EmptyState(
                        Icons.Rounded.VpnKey, stringResource(R.string.keysscreen_no_keys_yet),
                        stringResource(R.string.keysscreen_generate_a_key_on_this_device_where_the_private),
                        stringResource(R.string.keysscreen_add_a_key),
                    ) { showAdd = true }
                }
            } else {
                item {
                    Group {
                        identities.forEachIndexed { i, id ->
                            GroupRow(
                                title = id.name,
                                subtitle = buildString {
                                    append(id.publicKey.substringBefore(' '))
                                    append("  ")
                                    append(id.fingerprint.removePrefix("SHA256:").take(16))
                                    append("…")
                                    // A second line, deliberately: what changes how
                                    // connecting feels — a key you cannot copy, one
                                    // that needs touching, one that asks, one with a
                                    // certificate — should not need a tap to discover.
                                    val traits = buildList {
                                        if (id.hardware) add(id.backing.ifBlank { stringResource(R.string.keysscreen_in_the_keystore) })
                                        if (id.securityKey) add(stringResource(R.string.keysscreen_needs_the_key))
                                        if (id.certificate.isNotBlank()) add("certificate")
                                        if (id.requireAuth) add(stringResource(R.string.keysscreen_asks_each_use))
                                    }
                                    if (traits.isNotEmpty()) append("\n").append(traits.joinToString("  ·  "))
                                },
                                subtitleMono = true,
                                icon = Icons.Rounded.Key,
                                iconTint = HostAccents[Math.floorMod(id.id.hashCode(), HostAccents.size)],
                                onClick = { detail = id },
                            )
                            if (i < identities.lastIndex) RowDivider()
                        }
                    }
                }
                item {
                    Text(
                        stringResource(R.string.keysscreen_tap_a_key_to_see_and_share_its_public_half_add_i),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 32.dp, vertical = 14.dp),
                    )
                }
            }
        }
    }

    detail?.let { opened ->
        // Read back from the store: attaching or removing a certificate happens
        // from inside this sheet, and the copy it was opened with knows nothing
        // about that.
        val id = identities.firstOrNull { it.id == opened.id } ?: opened
        val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(onDismissRequest = { detail = null }, sheetState = state, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 28.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconTile(Icons.Rounded.Key, HostAccents[Math.floorMod(id.id.hashCode(), HostAccents.size)], size = 44, corner = 14)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(id.name, style = MaterialTheme.typography.titleLarge)
                        Text(id.publicKey.substringBefore(' '), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
                    }
                }
                Spacer(Modifier.height(18.dp))
                Text(stringResource(R.string.keysscreen_fingerprint), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                SelectionContainer { Text(id.fingerprint, style = CodeStyle.copy(fontSize = 12.sp)) }
                Spacer(Modifier.height(14.dp))
                Text(stringResource(R.string.keysscreen_public_key), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                SelectionContainer {
                    Text(
                        id.publicKey, style = CodeStyle.copy(fontSize = 12.sp), maxLines = 6,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                            .padding(12.dp)
                            .horizontalScroll(rememberScrollState()),
                    )
                }
                Spacer(Modifier.height(18.dp))
                CertificateBlock(
                    identity = id,
                    onAttach = { certText = id.certificate; certFor = id; detail = null },
                    onRemove = { app.store.upsertIdentity(id.copy(certificate = "")) },
                )
                if (id.securityKey) {
                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Security, null, Modifier.width(20.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            stringResource(R.string.keysscreen_the_private_half_is_on_the_security_key_not_on_t) +
                                "${if (SecurityKeyIdentity.transportOf(id) == KeyTransport.NFC) "hold the key to the back of the phone" else "plug the key in"} " +
                                stringResource(R.string.keysscreen_and_touch_it_if_you_lose_the_key_this_identity_i),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (id.hardware) {
                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.Fingerprint, null, Modifier.width(20.dp),
                            tint = if (id.requireAuth) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            if (id.requireAuth) {
                                stringResource(R.string.keysscreen_every_signature_asks_for_your_fingerprint_face_o)
                            } else {
                                stringResource(R.string.keysscreen_signs_without_asking_only_a_key_generated_with_a)
                            },
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = {
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("public key", id.publicKey))
                        Toast.makeText(context, context.getString(R.string.keysscreen_public_key_copied), Toast.LENGTH_SHORT).show()
                    }, Modifier.weight(1f)) {
                        Icon(Icons.Rounded.ContentCopy, null, Modifier.width(18.dp)); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.keysscreen_copy))
                    }
                    Button(onClick = {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, id.publicKey)
                        context.startActivity(Intent.createChooser(send, "Share public key"))
                    }, Modifier.weight(1f)) {
                        Icon(Icons.Rounded.Share, null, Modifier.width(18.dp)); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.keysscreen_share))
                    }
                }
                Spacer(Modifier.height(10.dp))
                Button(onClick = { pickHostFor = id; detail = null }, Modifier.fillMaxWidth(), enabled = hosts.isNotEmpty()) {
                    Icon(Icons.Rounded.Dns, null, Modifier.width(18.dp)); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.keysscreen_install_on_a_server))
                }
                Spacer(Modifier.height(6.dp))
                // The one thing that is not "do something with this key" but
                // "stop using this key", which is why it sits on its own above
                // deleting: rotating is the safe version of what people reach
                // for delete to do.
                // Rotation makes a new key and deploys it; a security key's
                // replacement is another security key, which has to be enrolled
                // on the token itself before anything can be deployed.
                if (!id.securityKey) {
                    TextButton(onClick = { detail = null; nav.navigate(Routes.keyRotation(id.id)) }, Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.Autorenew, null, Modifier.width(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.keysscreen_replace_this_key_everywhere))
                    }
                }
                // A P-256 key that arrived as a file can still go where a key
                // made in the keystore would have been.
                if (!id.hardware && !id.securityKey && id.publicKey.startsWith(HardwareKeys.SSH_TYPE + " ")) {
                    TextButton(onClick = { moveToKeystore = id; detail = null }, Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.Memory, null, Modifier.width(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.keysscreen_move_into_the_keystore))
                    }
                }
                Spacer(Modifier.height(2.dp))
                TextButton(onClick = { app.store.deleteIdentity(id.id); detail = null }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Delete, null, Modifier.width(18.dp), tint = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.keysscreen_delete_key), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    moveToKeystore?.let { id ->
        var requireAuth by remember { mutableStateOf(false) }
        var busy by remember { mutableStateOf(false) }
        // Asked first because it cannot be undone: once the keystore has the
        // key, nothing can read it back out, this app included.
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { if (!busy) moveToKeystore = null },
            title = { Text(stringResource(R.string.keysscreen_move_into_the_keystore_title, id.name)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.keysscreen_move_into_the_keystore_detail))
                    AskEachUse(requireAuth) { requireAuth = it }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    busy = true
                    scope.launch(Dispatchers.IO) {
                        val result = runCatching { moveIntoKeystore(id, requireAuth) }
                        withContext(Dispatchers.Main) {
                            result
                                .onSuccess { app.store.upsertIdentity(it); moveToKeystore = null }
                                .onFailure { busy = false; Toast.makeText(context, it.message ?: "the keystore would not take the key", Toast.LENGTH_LONG).show() }
                        }
                    }
                }) { Text(stringResource(R.string.keysscreen_move)) }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { moveToKeystore = null }) { Text(stringResource(R.string.keysscreen_cancel)) } },
        )
    }

    pickHostFor?.let { id ->
        ActionSheet(
            onDismiss = { pickHostFor = null },
            title = stringResource(R.string.keysscreen_install_on, id.name),
            actions = hosts.map { h -> SheetAction(h.displayName, iconFor(h.icon), subtitle = h.target) { installTarget = h to id; pickHostFor = null } },
        )
    }
    installTarget?.let { (h, id) -> InstallKeyDialog(raw = h, preselected = id, onDismiss = { installTarget = null }) }

    if (showAdd) {
        ActionSheet(
            onDismiss = { showAdd = false },
            title = stringResource(R.string.keysscreen_add_a_key),
            actions = listOf(
                SheetAction(stringResource(R.string.keysscreen_generate_a_key), Icons.Rounded.VpnKey, subtitle = stringResource(R.string.keysscreen_on_this_phone_or_inside_its_keystore)) {
                    showAdd = false
                    showGenerate = true
                },
                SheetAction(stringResource(R.string.keysscreen_add_a_security_key), Icons.Rounded.Security, subtitle = stringResource(R.string.keysscreen_a_fido2_key_you_plug_in_or_tap)) {
                    showAdd = false
                    showSecurityKey = true
                },
                SheetAction(stringResource(R.string.keysscreen_import_a_key), Icons.Rounded.FileOpen, subtitle = stringResource(R.string.keysscreen_an_openssh_or_pem_private_key_file)) {
                    showAdd = false
                    picker.launch(arrayOf("*/*"))
                },
            ),
        )
    }

    if (showSecurityKey) {
        SecurityKeySheet(onDismiss = { showSecurityKey = false }) { identity ->
            app.store.upsertIdentity(identity)
            showSecurityKey = false
        }
    }

    if (showGenerate) {
        val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        var name by remember { mutableStateOf("android-${android.os.Build.MODEL.lowercase().replace(' ', '-')}") }
        var kind by remember { mutableStateOf(NewKeyKind.Ed25519) }
        var curve by remember { mutableStateOf(0) }
        var rsaSize by remember { mutableStateOf(2) }
        var passphrase by remember { mutableStateOf("") }
        var requireAuth by remember { mutableStateOf(false) }
        var busy by remember { mutableStateOf(false) }
        ModalBottomSheet(onDismissRequest = { showGenerate = false }, sheetState = state, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(stringResource(R.string.keysscreen_generate_key), style = MaterialTheme.typography.titleLarge)
                Field(name, { name = it }, stringResource(R.string.keysscreen_name_comment))
                // A list rather than a row of tabs: five kinds do not fit across a
                // phone, and each needs its one line of why.
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NewKeyKind.entries.forEach { k ->
                        KindChoice(stringResource(k.title), stringResource(k.summary), selected = kind == k, onClick = { kind = k }) {
                            when (k) {
                                NewKeyKind.Ecdsa -> Segmented(EC_CURVES.map { it.first }, curve) { curve = it }
                                NewKeyKind.Rsa -> Segmented(RSA_SIZES.map { it.first }, rsaSize) { rsaSize = it }
                                else -> {}
                            }
                        }
                    }
                }
                when (kind) {
                    // Said up front, because the failure it avoids is a key that
                    // installs fine and is then refused at login.
                    NewKeyKind.PostQuantum -> stringResource(R.string.keysscreen_post_quantum_description)
                    // The honest trade: safest against a stolen phone, and
                    // impossible to move to another one.
                    NewKeyKind.Keystore -> stringResource(R.string.keysscreen_made_inside_this_device_s_keystore_and_never_rea)
                    // A line, not a warning dialog: these are fine today, Ed25519
                    // is no different from the other two, and most servers cannot
                    // take the post-quantum key yet, so a nag would be wrong more
                    // often than right. The connection itself is already
                    // post-quantum through the key exchange.
                    else -> stringResource(R.string.keysscreen_classical_note)
                }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                // A keystore key has no passphrase to protect: the hardware is
                // what protects it.
                if (kind != NewKeyKind.Keystore) {
                    Field(
                        passphrase, { passphrase = it }, stringResource(R.string.keysscreen_passphrase_optional),
                        visualTransformation = PasswordVisualTransformation(),
                        autofill = ContentType.NewPassword,
                    )
                } else {
                    // Offered here because here is the only place it can be:
                    // the keystore fixes this when it creates the key.
                    AskEachUse(requireAuth) { requireAuth = it }
                }
                Button(
                    enabled = name.isNotBlank() && !busy,
                    onClick = {
                        busy = true
                        scope.launch(Dispatchers.IO) {
                            try {
                                if (kind == NewKeyKind.Keystore) {
                                    val identity = Identity(name = name.trim(), hardware = true)
                                    val info = HardwareKeys.generate(identity.id, requireAuth)
                                    app.store.upsertIdentity(keystoreIdentity(identity, info))
                                    if (requireAuth && !info.userAuthRequired) {
                                        withContext(Dispatchers.Main) {
                                            Toast.makeText(
                                                context,
                                                context.getString(R.string.keysscreen_this_device_cannot_tie_a_key_to_your_fingerprint),
                                                Toast.LENGTH_LONG,
                                            ).show()
                                        }
                                    }
                                } else {
                                    val algo = when (kind) {
                                        NewKeyKind.PostQuantum -> KeyAlgorithm.ML_DSA44_ED25519
                                        NewKeyKind.Ecdsa -> EC_CURVES[curve].second
                                        NewKeyKind.Rsa -> RSA_SIZES[rsaSize].second
                                        else -> KeyAlgorithm.ED25519
                                    }
                                    val k = generateKey(algo, name.trim(), passphrase.ifEmpty { null })
                                    app.store.upsertIdentity(Identity(name = name.trim(), privateKey = k.privateKey, publicKey = k.publicKey, fingerprint = k.fingerprint, passphrase = passphrase))
                                }
                                withContext(Dispatchers.Main) { showGenerate = false }
                            } catch (e: Exception) {
                                withContext(Dispatchers.Main) { busy = false; Toast.makeText(context, e.message ?: "could not generate the key", Toast.LENGTH_LONG).show() }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (busy) stringResource(R.string.keysscreen_generating) else stringResource(R.string.keysscreen_generate)) }
            }
        }
    }

    importText?.let { text ->
        val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        var name by remember { mutableStateOf("imported key") }
        var passphrase by remember { mutableStateOf("") }
        var intoKeystore by remember { mutableStateOf(true) }
        var requireAuth by remember { mutableStateOf(false) }
        var busy by remember { mutableStateOf(false) }
        /** What the file turned out to be, once it opens with the passphrase so far. */
        var parsed by remember { mutableStateOf<KeyInfo?>(null) }
        val encrypted = text.contains("ENCRYPTED") || text.contains("bcrypt")
        LaunchedEffect(text, passphrase) {
            parsed = withContext(Dispatchers.IO) { runCatching { inspectKey(text, passphrase.ifEmpty { null }) }.getOrNull() }
        }
        val keyType = parsed?.publicKey?.substringBefore(' ')
        val keystoreCan = keyType == HardwareKeys.SSH_TYPE
        // Scrolls because the sheet pads itself above the keyboard: on a phone
        // the name and passphrase fields alone fill what is left, and the Import
        // button used to sit under the keyboard with no way to reach it.
        ModalBottomSheet(onDismissRequest = { if (!busy) importText = null }, sheetState = state, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(stringResource(R.string.keysscreen_import_key), style = MaterialTheme.typography.titleLarge)
                Text(
                    parsed?.let { "$keyType  ${it.fingerprint.removePrefix("SHA256:").take(16)}…" } ?: text.lineSequence().firstOrNull().orEmpty(),
                    style = CodeStyle.copy(fontSize = 12.sp), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Field(name, { name = it }, "Name")
                Field(
                    passphrase, { passphrase = it }, if (encrypted) "Passphrase" else stringResource(R.string.keysscreen_passphrase_if_any),
                    visualTransformation = PasswordVisualTransformation(),
                    autofill = ContentType.Password,
                )
                if (keystoreCan) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.keysscreen_move_into_the_keystore), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                stringResource(R.string.keysscreen_move_into_the_keystore_detail),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        AppSwitch(intoKeystore, { intoKeystore = it })
                    }
                    if (intoKeystore) AskEachUse(requireAuth) { requireAuth = it }
                } else if (parsed != null) {
                    // Said, not hidden: someone who came here to get a key off
                    // the filesystem should know why this one cannot go.
                    Text(
                        stringResource(R.string.keysscreen_only_p256_into_the_keystore),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Button(enabled = name.isNotBlank() && !busy, onClick = {
                    busy = true
                    scope.launch(Dispatchers.IO) {
                        try {
                            val k = inspectKey(text, passphrase.ifEmpty { null })
                            val identity = Identity(name = name.trim(), privateKey = text, publicKey = k.publicKey, fingerprint = k.fingerprint, passphrase = passphrase)
                            app.store.upsertIdentity(
                                if (keystoreCan && intoKeystore) moveIntoKeystore(identity, requireAuth) else identity,
                            )
                            withContext(Dispatchers.Main) { importText = null }
                        } catch (e: CoreException) {
                            withContext(Dispatchers.Main) { busy = false; Toast.makeText(context, context.getString(R.string.keysscreen_invalid_key, e.message), Toast.LENGTH_LONG).show() }
                        } catch (e: Exception) {
                            withContext(Dispatchers.Main) { busy = false; Toast.makeText(context, e.message ?: "could not import the key", Toast.LENGTH_LONG).show() }
                        }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.keysscreen_import)) }
            }
        }
    }

    certFor?.let { id ->
        val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        var parsed by remember { mutableStateOf<CertificateInfo?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        // Checked as it is typed or pasted, so a bad certificate is a message
        // under the field rather than a connection that fails next week.
        LaunchedEffect(certText) {
            val text = certText.trim()
            if (text.isEmpty()) {
                parsed = null
                error = null
                return@LaunchedEffect
            }
            withContext(Dispatchers.IO) {
                runCatching { inspectCertificate(text, id.publicKey.ifBlank { null }) }
                    .onSuccess { parsed = it; error = null }
                    .onFailure { parsed = null; error = it.message ?: "this is not a certificate" }
            }
        }
        ModalBottomSheet(onDismissRequest = { certFor = null }, sheetState = state, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(stringResource(R.string.keysscreen_certificate_for, id.name), style = MaterialTheme.typography.titleLarge)
                Text(
                    stringResource(R.string.keysscreen_paste_the_certificate_your_ca_issued_for_this_ke),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Field(
                    certText, { certText = it }, "Certificate",
                    mono = true, singleLine = false, minLines = 3,
                    error = error ?: parsed?.let { if (it.host) stringResource(R.string.keysscreen_that_is_a_host_certificate_which_identifies_a_se) else null },
                )
                OutlinedButton(onClick = { certPicker.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.FileOpen, null, Modifier.width(18.dp)); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.keysscreen_load_from_a_file))
                }
                parsed?.let { CertificateFacts(it) }
                Button(
                    enabled = parsed?.let { !it.host } == true,
                    onClick = { app.store.upsertIdentity(id.copy(certificate = certText.trim())); certFor = null },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.keysscreen_attach)) }
            }
        }
    }
}

/** What the Generate sheet can make, in the order it offers them. */
private enum class NewKeyKind(val title: Int, val summary: Int) {
    Ed25519(R.string.keysscreen_kind_ed25519, R.string.keysscreen_kind_ed25519_summary),
    PostQuantum(R.string.keysscreen_kind_post_quantum, R.string.keysscreen_kind_post_quantum_summary),
    Ecdsa(R.string.keysscreen_kind_ecdsa, R.string.keysscreen_kind_ecdsa_summary),
    Rsa(R.string.keysscreen_kind_rsa, R.string.keysscreen_kind_rsa_summary),
    Keystore(R.string.keysscreen_kind_keystore, R.string.keysscreen_kind_keystore_summary),
}

private val EC_CURVES = listOf("P-256" to KeyAlgorithm.ECDSA_P256, "P-384" to KeyAlgorithm.ECDSA_P384, "P-521" to KeyAlgorithm.ECDSA_P521)
private val RSA_SIZES = listOf("2048" to KeyAlgorithm.RSA2048, "3072" to KeyAlgorithm.RSA3072, "4096" to KeyAlgorithm.RSA4096)

/**
 * One kind of key in the Generate sheet: a card that fills in when chosen,
 * with any further choice for that kind (a curve, a size) inside it, so the
 * extra controls are only on screen for the kind they belong to.
 */
@Composable
private fun KindChoice(title: String, summary: String, selected: Boolean, onClick: () -> Unit, extra: @Composable () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(1.dp, if (selected) MaterialTheme.colorScheme.primary else Color.Transparent, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(12.dp))
            Icon(
                if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null, Modifier.size(22.dp),
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
            )
        }
        if (selected) {
            Box(Modifier.padding(top = 10.dp)) { extra() }
        }
    }
}

/** The switch for a keystore key that wants the person there for every signature. */
@Composable
private fun AskEachUse(checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.keysscreen_ask_before_every_use), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(R.string.keysscreen_a_fingerprint_face_or_the_screen_lock_for_each_s),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        AppSwitch(checked, onChange)
    }
}

/** An identity for a key the keystore now holds, described by what it granted. */
internal fun keystoreIdentity(identity: Identity, info: HardwareKeys.Info): Identity = identity.copy(
    hardware = true,
    privateKey = "",
    passphrase = "",
    publicKey = HardwareKeys.openSshPublicKey(identity.id, identity.name.ifBlank { "flintterm" }),
    fingerprint = HardwareKeys.fingerprint(identity.id),
    backing = when (info.backing) {
        HardwareKeys.Backing.StrongBox -> "StrongBox"
        HardwareKeys.Backing.TrustedEnvironment -> "Secure hardware"
        HardwareKeys.Backing.Software -> "Keystore (software)"
    } + if (info.onlyWhileUnlocked) ", unlocked only" else "",
    // What the keystore granted, not what was asked for.
    requireAuth = info.userAuthRequired,
)

/**
 * Move a P-256 file key into the keystore, keeping its id so every host and
 * account that uses it carries on doing so. The file copy is dropped from the
 * identity; the keystore copy has to be the same key, checked by fingerprint,
 * or nothing changes.
 */
internal fun moveIntoKeystore(identity: Identity, requireAuth: Boolean): Identity {
    val parts = p256Parts(identity.privateKey, identity.passphrase.ifEmpty { null })
        ?: throw IllegalArgumentException("only ECDSA P-256 keys can go into the keystore")
    val info = HardwareKeys.import(identity.id, parts.scalar, parts.point, requireAuth)
    val moved = keystoreIdentity(identity, info)
    if (moved.fingerprint != identity.fingerprint) {
        HardwareKeys.delete(identity.id)
        throw IllegalStateException("the keystore holds a different key than the file; nothing was changed")
    }
    return moved
}

/**
 * What a key's certificate is, or an invitation to attach one.
 *
 * The certificate is read again here rather than trusted from when it was
 * stored: certificates expire on their own, so the only honest answer is the one
 * from a moment ago.
 */
@Composable
private fun CertificateBlock(identity: Identity, onAttach: () -> Unit, onRemove: () -> Unit) {
    var parsed by remember(identity.certificate) { mutableStateOf<CertificateInfo?>(null) }
    var error by remember(identity.certificate) { mutableStateOf<String?>(null) }
    LaunchedEffect(identity.certificate) {
        if (identity.certificate.isBlank()) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            runCatching { inspectCertificate(identity.certificate, identity.publicKey.ifBlank { null }) }
                .onSuccess { parsed = it; error = null }
                .onFailure { parsed = null; error = it.message ?: "this certificate no longer parses" }
        }
    }
    Text(stringResource(R.string.keysscreen_certificate), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(6.dp))
    if (identity.certificate.isBlank()) {
        Text(
            stringResource(R.string.keysscreen_none_if_your_servers_trust_an_ssh_certificate_au),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onAttach, Modifier.fillMaxWidth()) {
            Icon(Icons.Rounded.Verified, null, Modifier.width(18.dp)); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.keysscreen_attach_a_certificate))
        }
    } else {
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        parsed?.let { CertificateFacts(it) }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = onAttach, Modifier.weight(1f)) { Text(stringResource(R.string.keysscreen_replace)) }
            OutlinedButton(onClick = onRemove, Modifier.weight(1f)) { Text(stringResource(R.string.keysscreen_remove), color = MaterialTheme.colorScheme.error) }
        }
    }
}

/** The parts of a certificate worth reading before relying on it. */
@Composable
private fun CertificateFacts(info: CertificateInfo) {
    val expired = info.validity != CertValidity.CURRENT
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(info.keyType, style = CodeStyle.copy(fontSize = 12.sp), color = MaterialTheme.colorScheme.tertiary)
        Text(
            stringResource(R.string.keysscreen_logs_in_as, certPrincipals(info)),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            certValidity(info),
            style = MaterialTheme.typography.bodySmall,
            color = if (expired) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (info.keyId.isNotBlank()) {
            Text(stringResource(R.string.keysscreen_issued_to, info.keyId), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SelectionContainer {
            Text("CA ${info.caFingerprint}", style = CodeStyle.copy(fontSize = 11.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Whom the CA said this certificate may log in as. */
internal fun certPrincipals(info: CertificateInfo): String =
    if (info.principals.isEmpty()) "any account" else info.principals.joinToString(", ")

/** Its validity window, in the terms that matter: is it usable now, and until when. */
internal fun certValidity(info: CertificateInfo): String = when (info.validity) {
    CertValidity.EXPIRED -> "Expired ${stamp(info.validBefore)}"
    CertValidity.NOT_YET_VALID -> "Not valid until ${stamp(info.validAfter)}. Check this device's clock"
    // Certificates issued without an expiry carry a time no calendar can print,
    // and OpenSSH's own "forever" is up there too.
    CertValidity.CURRENT -> if (info.validBefore >= NO_EXPIRY) "No expiry" else "Valid until ${stamp(info.validBefore)}"
}

/** Year 10000, past which a date is a way of saying "never". */
private const val NO_EXPIRY = 253_402_300_800L

private fun stamp(unixSeconds: Long): String =
    SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date(unixSeconds * 1000L))

/**
 * Adding a security key: pick how it is reached, what it should sign with, and
 * what to call it — then hold or plug it in and touch it.
 *
 * A transport this phone does not have is shown and disabled with the reason,
 * because "USB" greyed out with no explanation reads as a bug on a phone that
 * simply has no OTG.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SecurityKeySheet(onDismiss: () -> Unit, onEnrolled: (Identity) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val availability = remember { SecurityKeys.availability(context) }
    val transports = KeyTransport.entries
    var transport by remember { mutableStateOf(transports.firstOrNull { availability[it] == null } ?: KeyTransport.USB) }
    var algorithm by remember { mutableStateOf(SecurityKeyAlgorithm.Ed25519) }
    var name by remember { mutableStateOf("security key") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val blocked = availability[transport]
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(onDismissRequest = { if (!busy) onDismiss() }, sheetState = state, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(stringResource(R.string.keysscreen_add_a_security_key), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.keysscreen_the_private_key_is_made_on_the_token_and_stays_t),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Segmented(transports.map { it.label }, transports.indexOf(transport)) { transport = transports[it] }
            Text(
                blocked ?: when (transport) {
                    KeyTransport.USB -> stringResource(R.string.keysscreen_plug_the_key_into_this_phone_with_an_adapter_if)
                    KeyTransport.NFC -> stringResource(R.string.keysscreen_hold_the_key_against_the_back_of_the_phone_and_k)
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (blocked != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val algorithms = SecurityKeyAlgorithm.entries
            Segmented(algorithms.map { it.label }, algorithms.indexOf(algorithm)) { algorithm = algorithms[it] }
            Text(
                if (algorithm == SecurityKeyAlgorithm.Ed25519) {
                    stringResource(R.string.keysscreen_smaller_and_faster_not_every_key_supports_it_and)
                } else {
                    stringResource(R.string.keysscreen_nist_p_256_every_fido2_key_can_do_this_one)
                },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Field(name, { name = it }, stringResource(R.string.keysscreen_name_comment))
            problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            Button(
                enabled = name.isNotBlank() && !busy && blocked == null,
                onClick = {
                    busy = true
                    problem = null
                    scope.launch(Dispatchers.IO) {
                        // The waiting is on this thread; what to do about it is
                        // on screen already, drawn by SecurityKeyGate.
                        val result = runCatching { SecurityKeyIdentity.enroll(context, transport, algorithm, name.trim()) }
                        withContext(Dispatchers.Main) {
                            busy = false
                            result
                                .onSuccess { identity ->
                                    // A token with no Ed25519 quietly making an
                                    // ECDSA key would look like the choice being
                                    // ignored, so it is said out loud.
                                    SecurityKeyIdentity.substitution(algorithm, SecurityKeyIdentity.algorithmOf(identity))
                                        ?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
                                    onEnrolled(identity)
                                }
                                .onFailure { problem = it.message ?: "the security key could not be used" }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (busy) stringResource(R.string.keysscreen_waiting_for_the_key) else stringResource(R.string.keysscreen_add_security_key)) }
        }
    }
}
