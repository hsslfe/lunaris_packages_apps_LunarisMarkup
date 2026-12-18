/*
 * Copyright (C) 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lunaris.markup

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.os.Bundle
import android.transition.ChangeBounds
import android.transition.Transition
import android.transition.TransitionListenerAdapter
import android.widget.Toast
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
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

internal val LocalScreenshotEntry = staticCompositionLocalOf<MarkupActivity?> { null }

class MarkupActivity : ComponentActivity() {
    private var entering by mutableStateOf(false)
    private val releaseEntry = Runnable {
        if (entering) {
            entering = false
            startPostponedEnterTransition()
        }
    }

    private fun finishEntry() {
        window.decorView.removeCallbacks(releaseEntry)
        entering = false
    }

    override fun onDestroy() {
        window.decorView.removeCallbacks(releaseEntry)
        super.onDestroy()
    }

    private val viewModel: MarkupViewModel by viewModels()

    private val deleteConsent =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) viewModel.onDeleteConfirmed()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null && intent.getStringExtra("edit_source") == "screenshot") {
            entering = true
            window.sharedElementEnterTransition = ChangeBounds().apply {
                duration = 320L
                addListener(object : TransitionListenerAdapter() {
                    override fun onTransitionEnd(transition: Transition) = finishEntry()
                    override fun onTransitionCancel(transition: Transition) = finishEntry()
                })
                interpolator = android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)
            }
            postponeEnterTransition()
            // A failed decode or a launch without shared elements must never block editing.
            window.decorView.postDelayed(releaseEntry, 1200L)
        }
        viewModel.open(intent.data)
        setContent {
            CompositionLocalProvider(LocalScreenshotEntry provides if (entering) this else null) {
                MarkupTheme { MarkupScreen(viewModel, onClose = ::finish) }
            }
        }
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
