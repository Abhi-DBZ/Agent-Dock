package com.agentdock.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.agentdock.app.app
import com.agentdock.app.chat.Chats
import com.agentdock.app.chat.Rule
import com.agentdock.app.chat.Rules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Everything the person answered with "Always allow", to look at and take back. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AllowedScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val app = LocalContext.current.app
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    var rules by remember { mutableStateOf<List<Rule>?>(null) }
    var gone by remember { mutableStateOf<Rule?>(null) }
    LaunchedEffect(reload) {
        rules = withContext(Dispatchers.IO) {
            val names = (app.chats.all.value ?: app.chats.recent()).filter { Chats.isQuick(it.project) }.associate { it.project to it.title }
            Rules.all(app.linux) { p -> if (Chats.isQuick(p)) names[p] ?: "Chat without a name" else p }
        }
    }
    fun change(work: () -> Boolean, after: () -> Unit) {
        scope.launch { if (withContext(Dispatchers.IO) { work() }) { app.chats.renew(); after() }; reload++ }
    }
    Scaffold(topBar = { TopAppBar(title = { Text("Always allowed") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Lucide.ArrowBack, "Back") } }) }) { pad ->
        Box(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                item {
                    Text(if (rules?.isEmpty() == true) "Nothing yet. When you answer Claude with \"Always allow\", it shows up here and you can take it back."
                        else "Claude does these without asking. Delete one, and it asks again.", Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                }
                val list = rules.orEmpty()
                itemsIndexed(list, key = { _, r -> r.file.path + r.folder + r.text }) { n, r ->
                    Column(Modifier.animateItem()) {
                        if (n == 0 || list[n - 1].where != r.where) Text(r.where, Modifier.padding(start = 4.dp, top = 12.dp, bottom = 8.dp), style = MaterialTheme.typography.labelLarge, color = cs.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Surface(shape = RoundedCornerShape(18.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                            Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Marked(r.says, MaterialTheme.typography.bodyMedium, Modifier.weight(1f))
                                IconButton(onClick = { change({ Rules.remove(r) }) { gone = r } }) { Icon(Lucide.Delete, "Delete ${r.text}", tint = cs.onSurfaceVariant) }
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(96.dp)) }
            }
            gone?.let { r -> Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp)) { Undo("Claude asks again", r, onEnd = { gone = null }) { change({ Rules.restore(r) }) { gone = null } } } }
        }
    }
}

/** Says for a few seconds that something is gone, with the way to get it back. [what] is what it is about: a new one starts the time over. */
@Composable
internal fun Undo(text: String, what: Any, modifier: Modifier = Modifier, onEnd: () -> Unit, onUndo: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    LaunchedEffect(what) { delay(6000); onEnd() }
    Row(modifier.fillMaxWidth().clip(CircleShape).background(cs.surfaceContainerHighest).padding(start = 20.dp, end = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = onUndo) { Text("Undo") }
    }
}
