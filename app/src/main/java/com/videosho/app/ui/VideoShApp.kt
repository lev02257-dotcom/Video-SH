package com.videosho.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.videosho.app.viewmodel.ChatViewModel

@Composable
fun VideoShApp(viewModel: ChatViewModel) {
    val apiKey by viewModel.apiKeyState.collectAsState()
    if (apiKey.isNullOrBlank()) {
        KeyScreen(viewModel)
    } else {
        ChatScreen(viewModel)
    }
}
