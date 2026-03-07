package com.mclaudio

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.mclaudio.data.Project
import com.mclaudio.ui.chat.ChatScreen
import com.mclaudio.ui.chat.ChatViewModel
import com.mclaudio.ui.theme.MclaudioTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val viewModel: ChatViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleDeepLink(intent)
        setContent {
            MclaudioTheme {
                ChatScreen(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleDeepLink(intent)
    }

    private fun handleDeepLink(intent: Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme != "mclaudio") return

        when (uri.host) {
            "add-project" -> {
                val name = uri.getQueryParameter("name") ?: return
                val project = Project(
                    name = name,
                    description = uri.getQueryParameter("description") ?: "",
                    instructions = uri.getQueryParameter("instructions") ?: "",
                    mcpServerUrl = uri.getQueryParameter("mcp_url") ?: ""
                )
                viewModel.addProject(project)
            }
        }
    }
}
