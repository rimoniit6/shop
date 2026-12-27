package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.SyncClock
import com.example.data.ConflictEntity
import com.example.l10n.LocalStrings
import com.example.ui.components.EmptyStateCard
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.StatusSynced

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConflictsScreen(
    conflicts: List<ConflictEntity>,
    onBack: () -> Unit,
    onResolve: (ConflictEntity, keepLocal: Boolean) -> Unit,
    onSimulateConflict: () -> Unit
) {
    BackHandler { onBack() }
    val s = LocalStrings.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("${s.conflicts} (${conflicts.size})") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    TextButton(onClick = onSimulateConflict) { Text(s.simulateConflict, style = MaterialTheme.typography.labelSmall) }
                }
            )
        }
    ) { padding ->
        if (conflicts.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding)) {
                EmptyStateCard(s.noConflicts, Icons.Outlined.CheckCircle)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(conflicts, key = { it.id }) { c ->
                    ElevatedCard(shape = RoundedCornerShape(16.dp)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                "${c.tableName.uppercase()} • ${SyncClock.formatLocalDisplay(c.createdAt)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Surface(color = StatusSynced.copy(alpha = 0.1f), shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)) {
                                    Column(Modifier.padding(10.dp)) {
                                        Text("LOCAL", style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold), color = StatusSynced)
                                        Text(c.localSummary, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                Surface(color = AmberSecondary.copy(alpha = 0.12f), shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f)) {
                                    Column(Modifier.padding(10.dp)) {
                                        Text("REMOTE", style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold), color = AmberSecondary)
                                        Text(c.remoteSummary, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { onResolve(c, false) }, modifier = Modifier.weight(1f)) { Text(s.keepRemote) }
                                Button(onClick = { onResolve(c, true) }, modifier = Modifier.weight(1f)) { Text(s.keepLocal) }
                            }
                        }
                    }
                }
            }
        }
    }
}
