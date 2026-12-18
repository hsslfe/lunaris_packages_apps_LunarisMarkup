/*
 * Copyright (C) 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lunaris.markup

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import org.lunaris.markup.data.SharedImage
import org.lunaris.markup.ui.MarkupScreen
import org.lunaris.markup.ui.MarkupTheme

class MarkupActivity : ComponentActivity() {

    private val viewModel: MarkupViewModel by viewModels()

    private val deleteConsent =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) viewModel.onDeleteConfirmed()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        viewModel.open(intent.data)
        setContent { MarkupTheme { MarkupScreen(viewModel, onClose = ::finish) } }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { viewModel.events.collect(::handle) }
        }
    }

    private fun handle(event: MarkupEvent) {
        when (event) {
            is MarkupEvent.Saved -> {
                toast(R.string.saved)
                setResult(Activity.RESULT_OK, Intent().setData(event.uri))
                finish()
            }
            is MarkupEvent.Share -> share(event.image)
            is MarkupEvent.ConfirmDelete ->
                deleteConsent.launch(IntentSenderRequest.Builder(event.request.intentSender).build())
            MarkupEvent.Deleted -> {
                toast(R.string.deleted)
                finish()
            }
        }
    }

    private fun share(image: SharedImage) {
        val send =
            Intent(Intent.ACTION_SEND).apply {
                type = image.mimeType
                putExtra(Intent.EXTRA_STREAM, image.uri)
                clipData = ClipData.newUri(contentResolver, null, image.uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        startActivity(Intent.createChooser(send, null))
    }

    private fun toast(message: Int) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
