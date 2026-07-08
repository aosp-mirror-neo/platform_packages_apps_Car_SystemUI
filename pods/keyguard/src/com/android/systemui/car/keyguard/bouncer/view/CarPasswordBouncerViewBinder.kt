/*
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.systemui.car.keyguard.bouncer.view

import android.view.Display
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.runtime.snapshotFlow
import androidx.core.widget.addTextChangedListener
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.android.app.tracing.coroutines.launchTraced as launch
import com.android.keyguard.KeyguardPasswordView
import com.android.systemui.bouncer.ui.BouncerMessageView
import com.android.systemui.bouncer.ui.viewmodel.BouncerOverlayContentViewModel
import com.android.systemui.bouncer.ui.viewmodel.PasswordBouncerViewModel
import com.android.systemui.car.keyguard.CarPasswordEditText
import com.android.systemui.car.keyguard.R
import com.android.systemui.lifecycle.repeatWhenAttached

/** View binder for Password bouncer in Car SystemUI. */
object CarPasswordBouncerViewBinder {
    fun bind(
        view: KeyguardPasswordView,
        viewModel: PasswordBouncerViewModel,
        overlayContentViewModel: BouncerOverlayContentViewModel,
        onCancelClicked: () -> Unit,
    ) {
        val passwordEntry = view.findViewById<CarPasswordEditText>(R.id.passwordEntry)
        val switchImeButton = view.findViewById<View>(R.id.switch_ime_button)
        val cancelButton = view.findViewById<View>(R.id.cancel_button)
        val bouncerMessageView = view.findViewById<BouncerMessageView>(R.id.bouncer_message_view)

        if (bouncerMessageView != null) {
            CarBouncerMessageViewBinder.bind(bouncerMessageView, overlayContentViewModel.message)
        }

        passwordEntry?.setOnEditorActionListener { _, actionId, _ ->
            if (
                actionId == EditorInfo.IME_ACTION_DONE ||
                actionId == EditorInfo.IME_ACTION_GO ||
                actionId == EditorInfo.IME_ACTION_NEXT ||
                actionId == EditorInfo.IME_ACTION_SEND ||
                actionId == EditorInfo.IME_NULL
            ) {
                viewModel.onAuthenticateKeyPressed()
                true
            } else {
                false
            }
        }

        var isUpdatingText = false
        passwordEntry?.addTextChangedListener { s ->
            if (!isUpdatingText) {
                val text = s?.toString() ?: ""
                viewModel.textFieldState.edit { replace(0, length, text) }
            }
        }

        switchImeButton?.setOnClickListener {
            val displayId = view.display?.displayId ?: Display.DEFAULT_DISPLAY
            viewModel.onImeSwitcherButtonClicked(displayId)
        }

        cancelButton?.setOnClickListener { onCancelClicked() }

        view.repeatWhenAttached {
            passwordEntry?.requestFocus()
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.isImeSwitcherButtonVisible.collect { isVisible ->
                        switchImeButton?.visibility = if (isVisible) View.VISIBLE else View.GONE
                    }
                }

                launch {
                    snapshotFlow { viewModel.textFieldState.text.toString() }
                        .collect { text ->
                            if (passwordEntry != null && passwordEntry.text.toString() != text) {
                                isUpdatingText = true
                                passwordEntry.setText(text)
                                passwordEntry.setSelection(text.length)
                                isUpdatingText = false
                            }
                        }
                }

                launch {
                    snapshotFlow { viewModel.selectedUserId }
                        .collect { userId ->
                            passwordEntry?.selectedUserId = userId
                        }
                }
            }
        }
    }
}
