package com.royenterprise.aibusiness.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*

@Composable
fun WorkspaceSwitcherPill(
    workspaces: List<Pair<Long, String>>,
    activeId: Long?,
    onSelect: (Long) -> Unit
) {
    if (workspaces.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    val activeName = workspaces.firstOrNull { it.first == activeId }?.second ?: "Select workspace"
    Box {
        OutlinedButton(onClick = { expanded = true }) {
            Text("Workspace: $activeName")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            workspaces.forEach { (id, name) ->
                DropdownMenuItem(
                    text = { Text(name) },
                    onClick = {
                        expanded = false
                        onSelect(id)
                    }
                )
            }
        }
    }
}
