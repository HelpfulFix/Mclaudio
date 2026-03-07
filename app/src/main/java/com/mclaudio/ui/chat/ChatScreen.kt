package com.mclaudio.ui.chat

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.mclaudio.data.Project

@Composable
fun ChatScreen(viewModel: ChatViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsState()
    var showApiKeyDialog by remember { mutableStateOf(false) }
    var showProjectsDialog by remember { mutableStateOf(false) }
    var showTextInput by remember { mutableStateOf(false) }
    var textInput by remember { mutableStateOf("") }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.connect()
        }
    }

    // Show API key dialog on first launch (wait for prefs to load first)
    LaunchedEffect(uiState.isLoaded, uiState.needsApiKey) {
        if (uiState.isLoaded && uiState.needsApiKey) showApiKeyDialog = true
    }

    // Auto-scroll to bottom
    val listState = rememberLazyListState()
    LaunchedEffect(uiState.messages.size) {
        if (uiState.messages.isNotEmpty()) {
            listState.animateScrollToItem(uiState.messages.lastIndex)
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .imePadding()
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Mclaudio",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusIndicator(uiState)
                    IconButton(onClick = { showApiKeyDialog = true }) {
                        Icon(Icons.Default.Settings, "Settings")
                    }
                }
            }

            // Project selector
            if (!uiState.isConnected) {
                ProjectSelector(
                    projects = uiState.projects,
                    selectedProject = uiState.selectedProject,
                    onSelectProject = { viewModel.selectProject(it) },
                    onManageProjects = { showProjectsDialog = true },
                    onSync = { viewModel.syncProjects() }
                )
            } else if (uiState.selectedProject.isNotBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Project: ${uiState.selectedProject}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            // Error banner
            AnimatedVisibility(visible = uiState.error != null) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = uiState.error ?: "",
                            modifier = Modifier.weight(1f),
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall
                        )
                        TextButton(onClick = { viewModel.clearError() }) {
                            Text("Dismiss")
                        }
                    }
                }
            }

            // Messages
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(uiState.messages) { message ->
                    MessageBubble(message)
                }

                // Show live transcript while user is speaking
                if (uiState.isSpeaking) {
                    item {
                        SpeakingIndicator()
                    }
                }
            }

            // Bottom controls
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Text input (toggle-able)
                AnimatedVisibility(visible = showTextInput && uiState.isConnected) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = textInput,
                            onValueChange = { textInput = it },
                            modifier = Modifier.weight(1f),
                            placeholder = { Text("Type a message...") },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = {
                                viewModel.sendText(textInput)
                                textInput = ""
                            }),
                            singleLine = true
                        )
                        Spacer(Modifier.width(8.dp))
                        FilledIconButton(onClick = {
                            viewModel.sendText(textInput)
                            textInput = ""
                        }) {
                            Icon(Icons.Default.Send, "Send")
                        }
                    }
                }

                // Main controls row
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!uiState.isConnected) {
                        Button(
                            onClick = {
                                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            },
                            enabled = !uiState.isConnecting
                        ) {
                            Text(if (uiState.isConnecting) "Connecting..." else "Start")
                        }
                    } else {
                        // Mic toggle
                        VoiceButton(
                            isListening = uiState.isListening,
                            isSpeaking = uiState.isSpeaking,
                            isResponding = uiState.isResponding,
                            onToggle = {
                                if (uiState.isListening) viewModel.stopListening()
                                else viewModel.startListening()
                            }
                        )

                        // Text input toggle
                        TextButton(onClick = { showTextInput = !showTextInput }) {
                            Text(if (showTextInput) "Hide keyboard" else "Type instead")
                        }

                        // Disconnect
                        TextButton(onClick = { viewModel.disconnect() }) {
                            Text("End", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }

    // Projects dialog
    if (showProjectsDialog) {
        ManageProjectsDialog(
            projects = uiState.projects,
            onDismiss = { showProjectsDialog = false },
            onSave = { projects ->
                viewModel.saveProjects(projects)
                showProjectsDialog = false
            }
        )
    }

    // API Key dialog
    if (showApiKeyDialog) {
        ApiKeyDialog(
            currentKey = uiState.savedApiKey,
            onDismiss = { showApiKeyDialog = false },
            onSave = { key ->
                viewModel.saveApiKey(key)
                showApiKeyDialog = false
            }
        )
    }
}

@Composable
private fun VoiceButton(
    isListening: Boolean,
    isSpeaking: Boolean,
    isResponding: Boolean,
    onToggle: () -> Unit
) {
    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val scale by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = if (isSpeaking) 1.3f else if (isResponding) 1.1f else 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(600),
            repeatMode = RepeatMode.Reverse
        ),
        label = "scale"
    )

    val buttonColor = when {
        isSpeaking -> Color(0xFF4CAF50) // Green when user is speaking
        isResponding -> Color(0xFF2196F3) // Blue when AI is responding
        isListening -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.surfaceVariant
    }

    FilledIconButton(
        onClick = onToggle,
        modifier = Modifier
            .size(72.dp)
            .scale(scale),
        shape = CircleShape,
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = buttonColor)
    ) {
        Icon(
            imageVector = if (isListening) Icons.Default.Mic else Icons.Default.MicOff,
            contentDescription = if (isListening) "Mute" else "Unmute",
            modifier = Modifier.size(32.dp)
        )
    }
}

@Composable
private fun StatusIndicator(uiState: ChatUiState) {
    val color = when {
        uiState.isConnected && uiState.isListening -> Color(0xFF4CAF50)
        uiState.isConnected -> Color(0xFFFFC107)
        uiState.isConnecting -> Color(0xFFFFC107)
        else -> Color(0xFF757575)
    }
    val label = when {
        uiState.isSpeaking -> "Listening..."
        uiState.isResponding -> "Speaking..."
        uiState.isConnected && uiState.isListening -> "Ready"
        uiState.isConnected -> "Connected"
        uiState.isConnecting -> "Connecting..."
        else -> "Offline"
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(color, CircleShape)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun MessageBubble(message: ChatMessage) {
    if (message.role == "system") {
        Text(
            text = message.text,
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFF888888),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 1.dp)
        )
        return
    }
    val isUser = message.role == "user"
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(0.85f),
            shape = RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp,
                bottomStart = if (isUser) 16.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 16.dp
            ),
            colors = CardDefaults.cardColors(
                containerColor = if (isUser)
                    MaterialTheme.colorScheme.primaryContainer
                else
                    MaterialTheme.colorScheme.surfaceVariant
            )
        ) {
            Text(
                text = message.text,
                modifier = Modifier.padding(12.dp),
                color = if (isUser)
                    MaterialTheme.colorScheme.onPrimaryContainer
                else
                    MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SpeakingIndicator() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(8.dp),
        horizontalArrangement = Arrangement.End
    ) {
        Text(
            text = "Listening...",
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFF4CAF50)
        )
    }
}

@Composable
private fun ProjectSelector(
    projects: List<Project>,
    selectedProject: String,
    onSelectProject: (String) -> Unit,
    onManageProjects: () -> Unit,
    onSync: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (projects.isEmpty()) {
            AssistChip(
                onClick = onSync,
                label = { Text("Load projects") },
                leadingIcon = { Icon(Icons.Default.Refresh, null, Modifier.size(16.dp)) }
            )
        } else {
            projects.forEach { project ->
                FilterChip(
                    selected = project.name == selectedProject,
                    onClick = {
                        onSelectProject(
                            if (project.name == selectedProject) "" else project.name
                        )
                    },
                    label = { Text(project.name) }
                )
            }
            IconButton(onClick = onSync, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Refresh, "Sync", Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun ManageProjectsDialog(
    projects: List<Project>,
    onDismiss: () -> Unit,
    onSave: (List<Project>) -> Unit
) {
    var editableProjects by remember { mutableStateOf(projects) }
    var newName by remember { mutableStateOf("") }
    var newDescription by remember { mutableStateOf("") }
    var newInstructions by remember { mutableStateOf("") }
    var newMcpUrl by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Manage Projects") },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Existing projects
                editableProjects.forEach { project ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(project.name, style = MaterialTheme.typography.bodyMedium)
                            if (project.description.isNotBlank()) {
                                Text(
                                    project.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        IconButton(onClick = {
                            editableProjects = editableProjects.filter { it.name != project.name }
                        }) {
                            Icon(
                                Icons.Default.Delete, "Remove",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Text("Add project", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(4.dp))
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(4.dp))
                OutlinedTextField(
                    value = newDescription,
                    onValueChange = { newDescription = it },
                    label = { Text("Description (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(4.dp))
                OutlinedTextField(
                    value = newInstructions,
                    onValueChange = { newInstructions = it },
                    label = { Text("Instructions (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 3
                )
                Spacer(Modifier.height(4.dp))
                OutlinedTextField(
                    value = newMcpUrl,
                    onValueChange = { newMcpUrl = it },
                    label = { Text("MCP Server URL (optional)") },
                    placeholder = { Text("http://server:3000") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        if (newName.isNotBlank()) {
                            editableProjects = editableProjects + Project(
                                name = newName.trim(),
                                description = newDescription.trim(),
                                instructions = newInstructions.trim(),
                                mcpServerUrl = newMcpUrl.trim()
                            )
                            newName = ""
                            newDescription = ""
                            newInstructions = ""
                            newMcpUrl = ""
                        }
                    },
                    enabled = newName.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Add")
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(editableProjects) }) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun ApiKeyDialog(
    currentKey: String = "",
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var apiKey by remember { mutableStateOf("") }
    val hasSavedKey = currentKey.isNotBlank()
    val maskedKey = if (hasSavedKey) "sk-...${currentKey.takeLast(4)}" else ""

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("OpenAI API Key") },
        text = {
            Column {
                if (hasSavedKey) {
                    Text(
                        "Current key: $maskedKey",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Leave blank to keep existing key, or enter a new one.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(
                        "Enter your OpenAI API key to use GPT Realtime Mini.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text(if (hasSavedKey) "New API Key (optional)" else "API Key") },
                    placeholder = { Text("sk-...") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(apiKey.ifBlank { currentKey }) },
                enabled = apiKey.isNotBlank() || hasSavedKey
            ) {
                Text(if (hasSavedKey && apiKey.isBlank()) "Done" else "Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
