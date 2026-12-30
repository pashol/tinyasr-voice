package dev.tinyasrvoice

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.text.BidiFormatter
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect

class MainActivity : ComponentActivity() {
  override fun onCreate(state: Bundle?) {
    enableEdgeToEdge()
    super.onCreate(state)
    Store.init(this)
    setContent { VoiceTheme { Screen() } }
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Screen() {
  val context = LocalContext.current
  var query by rememberSaveable { mutableStateOf("") }
  var deleting by rememberSaveable { mutableStateOf<String?>(null) }
  var micAllowed by remember { mutableStateOf(false) }
  var imeEnabled by remember { mutableStateOf(false) }
  LifecycleResumeEffect(Unit) {
    micAllowed = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
      PackageManager.PERMISSION_GRANTED
    imeEnabled = context.getSystemService(InputMethodManager::class.java)
      .enabledInputMethodList.any { it.packageName == context.packageName }
    onPauseOrDispose {}
  }
  val askMic = rememberLauncherForActivityResult(
    ActivityResultContracts.RequestPermission()) { micAllowed = it }

  Store.error?.let {
    val message = stringResource(R.string.download_failed, it)
    LaunchedEffect(it) {
      Toast.makeText(context, message, Toast.LENGTH_LONG).show()
      Store.error = null
    }
  }
  // Keep the screen on while downloading.
  val view = androidx.compose.ui.platform.LocalView.current
  SideEffect { view.keepScreenOn = Store.progress.isNotEmpty() || Store.kirinkiProgress != null }

  val names = remember { Catalog.LANGUAGES.associateWith { languageName(it) } }
  val mine = Store.enabled.sortedBy { names[it] }
  val others = Catalog.LANGUAGES
    .filter { it !in Store.enabled }
    .filter {
      query.isBlank() || it.startsWith(query, true) ||
        names.getValue(it).contains(query, true) || nativeName(it).contains(query, true)
    }
    .sortedBy { names[it] }

  val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
  Scaffold(
    modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
    topBar = {
      LargeFlexibleTopAppBar(
        title = { Text(stringResource(R.string.app_name)) },
        subtitle = { Text(stringResource(R.string.subtitle)) },
        scrollBehavior = scroll)
    }
  ) { insets ->
    LazyColumn(
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(
        start = 16.dp, end = 16.dp,
        top = insets.calculateTopPadding(), bottom = insets.calculateBottomPadding() + 16.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
      if (!micAllowed || !imeEnabled) item(key = "setup") {
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
          shape = MaterialTheme.shapes.extraLarge,
          modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
        ) {
          Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.setup), style = MaterialTheme.typography.titleLargeEmphasized)
            if (!micAllowed) Button(
              onClick = { askMic.launch(Manifest.permission.RECORD_AUDIO) },
              shapes = ButtonDefaults.shapes()
            ) { Text(stringResource(R.string.allow_mic)) }
            if (!imeEnabled) Button(
              onClick = { context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) },
              shapes = ButtonDefaults.shapes()
            ) { Text(stringResource(R.string.enable_ime)) }
          }
        }
      }
      item(key = "model") {
        Header(stringResource(R.string.model))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          ModelRow("TinyASR", stringResource(R.string.tinyasr_text), !Store.kirinki,
            { Store.changeKirinki(false) })
          ModelRow("Kirinki Global", stringResource(R.string.kirinki_text,
              (Catalog.KIRINKI.size + 500_000) / 1_000_000),
            Store.kirinki, { Store.changeKirinki(true) }, Store.kirinkiProgress,
            if (Store.kirinkiInstalled) ({ Store.removeKirinki() }) else null)
        }
      }
      if (Store.kirinki) item(key = "kirinki") {
        Header(stringResource(R.string.settings))
        Text(
          Catalog.KIRINKI_CODES.keys.map { names.getValue(it) }.sorted().joinToString(", "),
          modifier = Modifier.padding(horizontal = 8.dp))
      } else {
        item(key = "live") {
          Spacer(Modifier.height(12.dp))
          ListItem(
            headlineContent = { Text(stringResource(R.string.live)) },
            supportingContent = { Text(stringResource(R.string.live_text)) },
            trailingContent = { Switch(Store.live, { Store.changeLive(it) }) },
            modifier = Modifier.clip(MaterialTheme.shapes.large))
        }
        if (mine.isNotEmpty()) item(key = "mine") { Header(stringResource(R.string.my_languages)) }
        items(mine, key = { it }) { code ->
          LanguageRow(code, names.getValue(code), installed = true) { deleting = code }
        }
        item(key = "all") {
          Header(stringResource(R.string.add_languages))
          OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(stringResource(R.string.search)) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
            singleLine = true,
            shape = CircleShapeFull,
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp))
        }
        items(others, key = { it }) { code ->
          LanguageRow(code, names.getValue(code), installed = false) { Store.add(code) }
        }
      }
      item(key = "about") { About() }
    }
  }

  deleting?.let { code ->
    AlertDialog(
      onDismissRequest = { deleting = null },
      title = { Text(stringResource(R.string.remove_title, languageName(code))) },
      text = { Text(stringResource(R.string.remove_text)) },
      confirmButton = {
        TextButton(onClick = { Store.remove(code); deleting = null }) {
          Text(stringResource(R.string.remove))
        }
      },
      dismissButton = {
        TextButton(onClick = { deleting = null }) { Text(stringResource(android.R.string.cancel)) }
      })
  }
}

private val CircleShapeFull = androidx.compose.foundation.shape.CircleShape

/** Version and links, at the end of the list. */
@Composable
private fun About() {
  val context = LocalContext.current
  val version = remember {
    context.packageManager.getPackageInfo(context.packageName, 0).versionName
  }
  val link = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary))
  val donate = stringResource(R.string.donate)
  Text(
    buildAnnotatedString {
      fun link(label: String, url: String) =
        withLink(LinkAnnotation.Url(url, link)) { append(label) }
      append("v$version — by ")
      link("pashol", "https://github.com/pashol")
      append(" • ")
      link("GitHub", "https://github.com/pashol/tinyasr-voice")
      append(" • ")
      link(donate, "https://ko-fi.com/gggentii")
    },
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    textAlign = TextAlign.Center,
    modifier = Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 8.dp))
}

@Composable
private fun Header(text: String) {
  Text(
    text,
    style = MaterialTheme.typography.titleMedium,
    color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(start = 8.dp, top = 16.dp, bottom = 8.dp))
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ModelRow(name: String, info: String, selected: Boolean, select: () -> Unit,
                     percent: Int? = null, remove: (() -> Unit)? = null) {
  ListItem(
    headlineContent = { Text(name) },
    supportingContent = {
      Column {
        Text(info)
        if (percent != null)
          LinearWavyProgressIndicator(
            progress = { percent / 100f },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
      }
    },
    leadingContent = { RadioButton(selected, onClick = null) },
    trailingContent = {
      if (percent != null) Text("$percent %")
      else if (remove != null)
        IconButton(onClick = remove, shapes = IconButtonDefaults.shapes()) {
          Icon(painterResource(R.drawable.ic_delete), stringResource(R.string.remove))
        }
    },
    modifier = Modifier.clip(MaterialTheme.shapes.large)
      .selectable(selected, role = Role.RadioButton, onClick = select))
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LanguageRow(code: String, name: String, installed: Boolean, action: () -> Unit) {
  val context = LocalContext.current
  val percent = Store.progress[code]
  // Keeps right-to-left names from reordering the text around them.
  val native = BidiFormatter.getInstance().unicodeWrap(nativeName(code))
  val info =
    if (installed) native
    else if (Store.pack(code) != null) stringResource(R.string.no_download, native)
    else stringResource(R.string.size, native,
      (Catalog.packsFor(code).first().size + 500_000) / 1_000_000)
  Surface(
    color = if (installed) MaterialTheme.colorScheme.secondaryContainer
    else MaterialTheme.colorScheme.surfaceContainer,
    shape = MaterialTheme.shapes.large,
    modifier = Modifier.fillMaxWidth()
  ) {
    Column {
      Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
          verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
          Text(name, style = MaterialTheme.typography.titleMedium)
          Text(info, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (percent != null)
          Text("$percent %", Modifier.padding(end = 12.dp))
        else if (installed)
          IconButton(onClick = action, shapes = IconButtonDefaults.shapes()) {
            Icon(painterResource(R.drawable.ic_delete), stringResource(R.string.remove))
          }
        else
          FilledTonalIconButton(onClick = action, shapes = IconButtonDefaults.shapes()) {
            Icon(painterResource(R.drawable.ic_download), stringResource(R.string.download))
          }
      }
      if (percent != null)
        LinearWavyProgressIndicator(
          progress = { percent / 100f },
          modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 12.dp))
    }
  }
}
