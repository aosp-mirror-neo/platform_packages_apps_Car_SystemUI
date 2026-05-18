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
package com.android.systemui.car.wm.scalableui.panel.ui

import android.graphics.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import com.android.systemui.CarSysuiTestCase
import com.android.systemui.car.CarSystemUiTest
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@CarSystemUiTest
@RunWith(AndroidJUnit4::class)
@SmallTest
class CompatibilityToolbarUiStateTest : CarSysuiTestCase() {

    private lateinit var uiState: CompatibilityToolbarUiState

    @Before
    fun setUp() {
        uiState = CompatibilityToolbarUiState()
    }

    @Test
    fun updateToolbarState_boundsEmpty_returnsClosed() {
        val displayBounds = Rect(0, 0, 1000, 1000)
        val panelBounds = Rect() // Empty

        uiState.updateToolbarState(panelBounds, displayBounds, panelIsVisible = true)

        assertThat(uiState.uiState.value).isEqualTo(CompatibilityToolbarState.Closed)
    }

    @Test
    fun updateToolbarState_boundsOutsideDisplay_returnsClosed() {
        val displayBounds = Rect(0, 0, 1000, 1000)
        val panelBounds = Rect(1001, 0, 2000, 1000) // Outside

        uiState.updateToolbarState(panelBounds, displayBounds, panelIsVisible = true)

        assertThat(uiState.uiState.value).isEqualTo(CompatibilityToolbarState.Closed)
    }

    @Test
    fun updateToolbarState_areaCoverageLessThan90Percent_returnsOpen() {
        val displayBounds = Rect(0, 0, 1000, 1000) // Area = 1,000,000
        // 89% coverage: 890,000
        val panelBounds = Rect(0, 0, 890, 1000)

        uiState.updateToolbarState(panelBounds, displayBounds, panelIsVisible = true)

        assertThat(uiState.uiState.value).isEqualTo(CompatibilityToolbarState.Open)
    }

    @Test
    fun updateToolbarState_areaCoverageExactly90Percent_returnsOpen() {
        val displayBounds = Rect(0, 0, 1000, 1000) // Area = 1,000,000
        // 90% coverage: 900,000
        val panelBounds = Rect(0, 0, 900, 1000)

        uiState.updateToolbarState(panelBounds, displayBounds, panelIsVisible = true)

        assertThat(uiState.uiState.value).isEqualTo(CompatibilityToolbarState.Open)
    }

    @Test
    fun updateToolbarState_areaCoverageGreaterThan90Percent_returnsImmersive() {
        val displayBounds = Rect(0, 0, 1000, 1000) // Area = 1,000,000
        // 91% coverage: 910,000
        val panelBounds = Rect(0, 0, 910, 1000)

        uiState.updateToolbarState(panelBounds, displayBounds, panelIsVisible = true)

        assertThat(uiState.uiState.value).isEqualTo(CompatibilityToolbarState.Immersive)
    }

    @Test
    fun updateToolbarState_panelNotVisible_returnsClosed() {
        val displayBounds = Rect(0, 0, 1000, 1000)
        val panelBounds = Rect(0, 0, 910, 1000) // Normally Immersive

        uiState.updateToolbarState(panelBounds, displayBounds, panelIsVisible = false)

        assertThat(uiState.uiState.value).isEqualTo(CompatibilityToolbarState.Closed)
    }
}
