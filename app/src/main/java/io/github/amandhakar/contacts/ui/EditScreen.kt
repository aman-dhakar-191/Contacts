@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package io.github.amandhakar.contacts.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import io.github.amandhakar.contacts.AppViewModel
import io.github.amandhakar.contacts.data.AccountInfo
import io.github.amandhakar.contacts.data.ContactDetail
import io.github.amandhakar.contacts.data.CallerNames
import io.github.amandhakar.contacts.data.ContactDraft
import io.github.amandhakar.contacts.data.DraftEmail
import io.github.amandhakar.contacts.data.DraftPhone
import io.github.amandhakar.contacts.data.PhoneDedupe
import io.github.amandhakar.contacts.util.PhoneUtil
import io.github.amandhakar.contacts.util.SuggestedName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

@Composable
fun EditScreen(vm: AppViewModel, id: Long?, prefillNumber: String?) {
    val ctx = LocalContext.current
    val accounts by vm.accounts.collectAsState()
    val groups by vm.groups.collectAsState()

    var loaded by remember { mutableStateOf(id == null) }
    var detail by remember { mutableStateOf<ContactDetail?>(null) }
    var name by remember { mutableStateOf("") }
    val phones = remember { mutableStateListOf<DraftPhone>() }
    val emails = remember { mutableStateListOf<DraftEmail>() }
    var groupIds by remember { mutableStateOf(setOf<Long>()) }
    var account by remember { mutableStateOf<AccountInfo?>(null) }
    var accountMenu by remember { mutableStateOf(false) }
    var photoBytes by remember { mutableStateOf<ByteArray?>(null) }
    var photoPreview by remember { mutableStateOf<Bitmap?>(null) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(id) {
        if (id != null) {
            val d = withContext(Dispatchers.IO) { vm.contactsRepo.detail(id) }
            if (d != null) {
                detail = d; name = d.name
                // Only numbers this app may change go in the editor; ones another app keeps (WhatsApp...) are listed below.
                phones.clear(); phones.addAll(d.phones.filter { !it.readOnly }.map { DraftPhone(it.type, it.number, it.dataId, it.rawContactId, it.source) })
                emails.clear(); emails.addAll(d.emailRows.filter { !it.readOnly }.map { DraftEmail(it.address, it.dataId, it.rawContactId, it.source) })
                groupIds = d.groupIds
            }
            loaded = true
        } else {
            phones.add(DraftPhone(Phone.TYPE_MOBILE, prefillNumber?.takeIf { it.isNotBlank() } ?: ""))
            // Adding a number from Recents, Call details or the keypad: fill in the name Android or caller ID gave
            // for it, if any, so it only needs checking. Left empty when nothing is known.
            if (!prefillNumber.isNullOrBlank() && name.isBlank()) {
                val key = PhoneUtil.key(prefillNumber)
                val logNames = vm.history.value.filter { PhoneUtil.key(it.number) == key }.map { it.cachedName }
                val remembered = if (vm.prefs.rememberCallerNames) CallerNames(ctx).get(prefillNumber) else null
                SuggestedName.pick(logNames, remembered)?.let { name = it }
            }
            account = vm.defaultAccount()?.let { AccountInfo(it.name, it.type) }
        }
    }

    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val src = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return@rememberLauncherForActivityResult
            val scale = 512f / maxOf(src.width, src.height).coerceAtLeast(1)
            val bmp = if (scale < 1f) Bitmap.createScaledBitmap(src, (src.width * scale).toInt(), (src.height * scale).toInt(), true) else src
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
            photoBytes = out.toByteArray(); photoPreview = bmp
        } catch (_: Exception) {
            Toast.makeText(ctx, "Couldn't read that picture", Toast.LENGTH_SHORT).show()
        }
    }

    val effAccount = if (id == null) account else detail?.account
    val availableGroups = groups.filter { it.accountName == effAccount?.name && it.accountType == effAccount?.type }
    val choices = buildList {
        add(AccountInfo(null, null))
        accounts.filter { it.isGoogle }.forEach { add(AccountInfo(it.name, it.type)) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (id == null) "New contact" else "Edit contact") },
                navigationIcon = { IconButton(onClick = { vm.pop() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    TextButton(
                        enabled = !saving && loaded && (name.isNotBlank() || phones.any { it.number.isNotBlank() }),
                        onClick = {
                            saving = true
                            val draft = ContactDraft(
                                id = id, rawContactId = detail?.rawContactId,
                                name = name.trim().ifBlank { phones.firstOrNull { it.number.isNotBlank() }?.number ?: "" },
                                phones = phones.toList(), emails = emails.toList(), groupIds = groupIds.filter { g -> availableGroups.any { it.id == g } }.toSet(),
                                account = account, photo = photoBytes,
                                originalPhones = detail?.phones.orEmpty(), originalEmails = detail?.emailRows.orEmpty(),
                            )
                            vm.saveContact(draft) { ok ->
                                saving = false
                                if (ok) vm.pop() else Toast.makeText(ctx, "Couldn't save the contact", Toast.LENGTH_LONG).show()
                            }
                        },
                    ) { Text("Save") }
                },
            )
        },
    ) { pad ->
        if (!loaded) return@Scaffold
        Column(Modifier.padding(pad).padding(16.dp).fillMaxSize().verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val pb = photoPreview
                if (pb != null) {
                    Image(pb.asImageBitmap(), null, Modifier.size(72.dp).clip(CircleShape).clickable { pickPhoto.launch("image/*") }, contentScale = ContentScale.Crop)
                } else {
                    Box72(name, detail?.photoUri) { pickPhoto.launch("image/*") }
                }
                TextButton(onClick = { pickPhoto.launch("image/*") }) { Text("Choose photo") }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
            // When the contact is linked from more than one account, say which account each number is saved in.
            val manySources = (detail?.sources?.count { !it.readOnly } ?: 0) > 1
            val mainRaw = detail?.rawContactId
            val mainLabel = detail?.sources?.firstOrNull { it.id == mainRaw }?.label
            phones.forEachIndexed { i, p ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        p.number, { phones[i] = p.copy(number = it) }, label = { Text("Phone") }, singleLine = true,
                        supportingText = if (manySources) ({ Text("Saved in ${p.source ?: mainLabel ?: "this contact"}") }) else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { phones.removeAt(i) }) { Icon(Icons.Filled.Close, "Remove") }
                }
            }
            val dupPhones = PhoneDedupe.duplicateIndexes(phones, { it.number }, { it.rawContactId }, mainRaw)
            val dupEmails = PhoneDedupe.duplicateEmailIndexes(emails, { it.address }, { it.rawContactId }, mainRaw)
            Row {
                TextButton(onClick = { phones.add(DraftPhone(Phone.TYPE_MOBILE, "")) }) { Text("Add phone") }
                if (dupPhones.isNotEmpty() || dupEmails.isNotEmpty()) {
                    TextButton(onClick = {
                        dupPhones.asReversed().forEach { phones.removeAt(it) }
                        dupEmails.asReversed().forEach { emails.removeAt(it) }
                        val n = dupPhones.size + dupEmails.size
                        Toast.makeText(ctx, "Removed $n duplicate${if (n == 1) "" else "s"}. Tap Save to keep the change.", Toast.LENGTH_LONG).show()
                    }) { Text("Remove duplicates") }
                }
            }
            val locked = detail?.phones?.filter { it.readOnly }.orEmpty()
            if (locked.isNotEmpty()) {
                // Numbers another app keeps (WhatsApp, Telegram...). Only that app can change them, and the contact
                // page already shows each number once, so they're listed here just so nothing is a mystery.
                val keys = phones.map { PhoneDedupe.key(it.number) }.toSet()
                val shown = locked.filter { PhoneDedupe.key(it.number) !in keys }.distinctBy { PhoneDedupe.key(it.number) }
                val apps = locked.mapNotNull { it.source }.distinct().joinToString(", ")
                Text(
                    if (shown.isEmpty()) "${apps.ifBlank { "Another app" }} also keeps a copy of these numbers. Only that app can change its copy."
                    else "Kept by ${apps.ifBlank { "another app" }}, which is the only app that can change them: " + shown.joinToString(", ") { it.number },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                )
            }
            emails.forEachIndexed { i, e ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        e.address, { emails[i] = e.copy(address = it) }, label = { Text("Email") }, singleLine = true,
                        supportingText = if (manySources) ({ Text("Saved in ${e.source ?: mainLabel ?: "this contact"}") }) else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { emails.removeAt(i) }) { Icon(Icons.Filled.Close, "Remove") }
                }
            }
            TextButton(onClick = { emails.add(DraftEmail("")) }) { Text("Add email") }

            if (availableGroups.isNotEmpty()) {
                Text("Labels", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                FlowRow {
                    availableGroups.forEach { g ->
                        FilterChip(
                            selected = g.id in groupIds,
                            onClick = { groupIds = if (g.id in groupIds) groupIds - g.id else groupIds + g.id },
                            label = { Text(g.title) }, modifier = Modifier.padding(end = 8.dp),
                        )
                    }
                }
            }
            if (id != null) {
                Spacer(Modifier.height(12.dp))
                Text("Syncs with", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(detail?.account?.title ?: "", Modifier.padding(vertical = 4.dp))
            }
            if (id == null) {
                Spacer(Modifier.height(12.dp))
                Text("Save to", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                TextButton(onClick = { accountMenu = true }) { Text(account?.title ?: "Phone only (not synced)") }
                DropdownMenu(expanded = accountMenu, onDismissRequest = { accountMenu = false }) {
                    choices.forEach { a ->
                        DropdownMenuItem(text = { Text(a.title) }, onClick = { account = a; accountMenu = false; groupIds = emptySet() })
                    }
                }
            }
        }
    }
}

@Composable
private fun Box72(name: String, photoUri: String?, onClick: () -> Unit) {
    androidx.compose.foundation.layout.Box(Modifier.clickable(onClick = onClick)) { Avatar(name, photoUri, 72.dp) }
}
