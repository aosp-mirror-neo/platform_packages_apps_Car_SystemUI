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

package com.android.systemui.car.keyguard.bouncer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import com.android.compose.animation.scene.ObservableTransitionState
import com.android.compose.animation.scene.SceneKey
import com.android.systemui.SysuiTestCase
import com.android.systemui.authentication.data.repository.fakeAuthenticationRepository
import com.android.systemui.authentication.domain.interactor.authenticationInteractor
import com.android.systemui.authentication.shared.model.AuthenticationMethodModel
import com.android.systemui.bouncer.domain.interactor.AlternateBouncerInteractor
import com.android.systemui.bouncer.domain.interactor.alternateBouncerInteractor
import com.android.systemui.car.CarSystemUiTest
import com.android.systemui.deviceentry.domain.interactor.DeviceEntryInteractor
import com.android.systemui.deviceentry.domain.interactor.DeviceUnlockedInteractor
import com.android.systemui.deviceentry.domain.interactor.RestrictedModeInteractor
import com.android.systemui.deviceentry.domain.interactor.deviceEntryInteractor
import com.android.systemui.deviceentry.domain.interactor.deviceUnlockedInteractor
import com.android.systemui.deviceentry.domain.interactor.restrictedModeInteractor
import com.android.systemui.keyguard.DismissCallbackRegistry
import com.android.systemui.keyguard.data.repository.fakeKeyguardRepository
import com.android.systemui.keyguard.data.windowManagerLockscreenVisibilityManager
import com.android.systemui.keyguard.dismissCallbackRegistry
import com.android.systemui.keyguard.domain.interactor.KeyguardInteractor
import com.android.systemui.keyguard.domain.interactor.KeyguardOcclusionInteractor
import com.android.systemui.keyguard.domain.interactor.KeyguardShowWhileAwakeInteractor
import com.android.systemui.keyguard.domain.interactor.KeyguardWakeDirectlyToGoneInteractor
import com.android.systemui.keyguard.domain.interactor.ShowWhileAwakeReason
import com.android.systemui.keyguard.domain.interactor.TrustInteractor
import com.android.systemui.keyguard.domain.interactor.keyguardEnabledInteractor
import com.android.systemui.keyguard.domain.interactor.keyguardInteractor
import com.android.systemui.keyguard.domain.interactor.keyguardOcclusionInteractor
import com.android.systemui.keyguard.domain.interactor.keyguardShowWhileAwakeInteractor
import com.android.systemui.keyguard.domain.interactor.keyguardWakeDirectlyToGoneInteractor
import com.android.systemui.keyguard.domain.interactor.trustInteractor
import com.android.systemui.kosmos.collectLastValue
import com.android.systemui.kosmos.runCurrent
import com.android.systemui.kosmos.runTest
import com.android.systemui.kosmos.testScope
import com.android.systemui.power.data.model.PowerButtonLaunchEvent
import com.android.systemui.power.domain.interactor.PowerInteractor
import com.android.systemui.power.domain.interactor.PowerInteractor.Companion.setAsleepForTest
import com.android.systemui.power.domain.interactor.PowerInteractor.Companion.setAwakeForTest
import com.android.systemui.power.domain.interactor.powerInteractor
import com.android.systemui.scene.data.repository.setSceneTransition
import com.android.systemui.scene.data.repository.unlockDevice
import com.android.systemui.scene.domain.interactor.onBootTransitionInteractor
import com.android.systemui.scene.domain.interactor.sceneInteractor
import com.android.systemui.scene.shared.flag.SceneContainerFlag
import com.android.systemui.scene.shared.model.Overlays
import com.android.systemui.scene.shared.model.Scenes
import com.android.systemui.statusbar.pipeline.mobile.data.repository.fakeMobileConnectionsRepository
import com.android.systemui.testKosmos
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.anyString
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.spy
import org.mockito.Mockito.verify
import org.mockito.kotlin.whenever

@CarSystemUiTest
@OptIn(ExperimentalCoroutinesApi::class)
@SmallTest
@RunWith(AndroidJUnit4::class)
class CarBouncerSceneContainerStartableTest : SysuiTestCase() {

    private val kosmos = testKosmos()
    private val testScope = kosmos.testScope

    private val wmlvm = kosmos.windowManagerLockscreenVisibilityManager

    private lateinit var underTest: CarBouncerSceneContainerStartable

    @Before
    fun setUp() {
        SceneContainerFlag.isEnabledOnVariant = true
        underTest = createUnderTest()
    }

    @Test
    fun maybeShowLockscreenOnStart_callsWindowManager() =
        kosmos.runTest {
            underTest.start()
            runCurrent()

            verify(windowManagerLockscreenVisibilityManager).setLockscreenShowing(
                kosmos.onBootTransitionInteractor.showLockscreenOnBoot(),
                "initial lockscreen visibility on start()",
            )
        }

    @Test
    fun showBouncerWhenTransitioningToLockscreen() =
        kosmos.runTest {
            val currentOverlays by collectLastValue(sceneInteractor.currentOverlays)

            underTest.start()
            runCurrent()

            // GIVEN we are transitioning to Lockscreen
            kosmos.setSceneTransition(
                ObservableTransitionState.Transition(
                    fromScene = Scenes.Gone,
                    toScene = Scenes.Lockscreen,
                    currentScene = flowOf(Scenes.Lockscreen),
                    progress = flowOf(0.5f),
                    isInitiatedByUserInput = false,
                    isUserInputOngoing = flowOf(false),
                )
            )
            runCurrent()

            // THEN bouncer overlay should be shown
            assertThat(currentOverlays).contains(Overlays.Bouncer)
        }

    @Test
    fun restrictedModeActive_showsBouncer() =
        kosmos.runTest {
            val currentSceneKey by collectLastValue(sceneInteractor.currentScene)
            val currentOverlays by collectLastValue(sceneInteractor.currentOverlays)

            underTest.start()
            runCurrent()

            // GIVEN restricted mode becomes active
            kosmos.fakeMobileConnectionsRepository.isAnySimSecure.value = true
            runCurrent()

            // THEN scene should change to Lockscreen and Bouncer overlay should show
            assertThat(currentSceneKey).isEqualTo(Scenes.Lockscreen)
            assertThat(currentOverlays).contains(Overlays.Bouncer)
        }

    @Test
    fun deviceWakesUp_canWakeDirectlyToGone_transitionsToGone() =
        kosmos.runTest {
            val scenes = mutableListOf<SceneKey>()
            val job = testScope.launch {
                sceneInteractor.currentScene.collect { scenes.add(it) }
            }

            underTest.start()
            runCurrent()

            // GIVEN device is unlocked and keyguard is disabled (can wake directly to gone)
            kosmos.unlockDevice()
            kosmos.fakeKeyguardRepository.setKeyguardEnabledPerKeyguardService(false)
            runCurrent()

            // GIVEN device is asleep
            kosmos.powerInteractor.setAsleepForTest()
            runCurrent()

            // WHEN device wakes up
            kosmos.powerInteractor.setAwakeForTest()
            runCurrent()

            job.cancel()
            assertThat(scenes).containsExactly(
                Scenes.Lockscreen,
                Scenes.Gone,
                Scenes.Lockscreen,
                Scenes.Gone
            ).inOrder()
        }

    @Test
    fun handleBouncerHiding_authMethodChangedToNonSecure_hidesBouncer() =
        kosmos.runTest {
            val currentOverlays by collectLastValue(sceneInteractor.currentOverlays)
            kosmos.fakeAuthenticationRepository.setAuthenticationMethod(
                AuthenticationMethodModel.Pin
            )
            underTest.start()
            runCurrent()

            // Force show bouncer overlay (using restricted mode as we know it works)
            kosmos.fakeMobileConnectionsRepository.isAnySimSecure.value = true
            runCurrent()
            assertThat(currentOverlays).contains(Overlays.Bouncer)

            // WHEN auth method changes to non-secure
            kosmos.fakeAuthenticationRepository.setAuthenticationMethod(
                AuthenticationMethodModel.None
            )
            runCurrent()

            // THEN bouncer overlay is hidden
            assertThat(currentOverlays).doesNotContain(Overlays.Bouncer)
        }

    @Test
    fun handlePowerState_powerButtonEntered_unlocksAndTransitionsToGone() =
        kosmos.runTest {
            val spyDeviceUnlockedInteractor = spy(kosmos.deviceUnlockedInteractor)
            val spyPowerInteractor = spy(kosmos.powerInteractor)
            val powerButtonLaunchEvents = MutableSharedFlow<PowerButtonLaunchEvent>()
            doReturn(powerButtonLaunchEvents).whenever(spyPowerInteractor).powerButtonLaunchEvents
            doReturn(
                true
            ).whenever(spyDeviceUnlockedInteractor).unlockNowForPowerButtonGesture(anyString())

            val localUnderTest = createUnderTest(
                deviceUnlockedInteractor = spyDeviceUnlockedInteractor,
                powerInteractor = spyPowerInteractor
            )

            val currentSceneKey by collectLastValue(sceneInteractor.currentScene)
            localUnderTest.start()
            runCurrent()

            // GIVEN current scene is Lockscreen
            sceneInteractor.changeScene(Scenes.Lockscreen, "test setup")
            runCurrent()
            assertThat(currentSceneKey).isEqualTo(Scenes.Lockscreen)

            // WHEN power button launch event LAUNCH_FROM_ENTERED is received
            powerButtonLaunchEvents.emit(PowerButtonLaunchEvent.LAUNCH_FROM_ENTERED)
            runCurrent()

            // THEN device unlocked should be requested and scene should transition to Gone
            verify(spyDeviceUnlockedInteractor).unlockNowForPowerButtonGesture(
                "double-tap power gesture while asleep/waking from entered"
            )
            assertThat(currentSceneKey).isEqualTo(Scenes.Gone)
        }

    @Test
    fun handlePowerState_powerButtonNotEntered_wakeDirectlyToGone_unlocksAndTransitionsToGone() =
        kosmos.runTest {
            val spyDeviceUnlockedInteractor = spy(kosmos.deviceUnlockedInteractor)
            val spyPowerInteractor = spy(kosmos.powerInteractor)
            val powerButtonLaunchEvents = MutableSharedFlow<PowerButtonLaunchEvent>()
            doReturn(powerButtonLaunchEvents).whenever(spyPowerInteractor).powerButtonLaunchEvents
            doReturn(
                true
            ).whenever(spyDeviceUnlockedInteractor).unlockNowForPowerButtonGesture(anyString())

            val spyWakeDirectlyToGoneInteractor = spy(kosmos.keyguardWakeDirectlyToGoneInteractor)
            doReturn(
                MutableStateFlow(true)
            ).whenever(spyWakeDirectlyToGoneInteractor).canWakeDirectlyToGone

            val localUnderTest = createUnderTest(
                deviceUnlockedInteractor = spyDeviceUnlockedInteractor,
                powerInteractor = spyPowerInteractor,
                wakeDirectlyToGoneInteractor = spyWakeDirectlyToGoneInteractor
            )

            val currentSceneKey by collectLastValue(sceneInteractor.currentScene)
            localUnderTest.start()
            runCurrent()

            // GIVEN current scene is Lockscreen
            sceneInteractor.changeScene(Scenes.Lockscreen, "test setup")
            runCurrent()

            // WHEN power button launch event LAUNCH_FROM_NOT_ENTERED is received
            powerButtonLaunchEvents.emit(PowerButtonLaunchEvent.LAUNCH_FROM_NOT_ENTERED)
            runCurrent()

            // THEN device unlocked should be requested and scene should transition to Gone
            verify(spyDeviceUnlockedInteractor).unlockNowForPowerButtonGesture(
                "double-tap power gesture while asleep/waking from entered"
            )
            assertThat(currentSceneKey).isEqualTo(Scenes.Gone)
        }

    @Test
    fun handlePowerState_powerButtonNotEntered_cannotWakeDirectlyToGone_transitionsToOccluded() =
        kosmos.runTest {
            val spyPowerInteractor = spy(kosmos.powerInteractor)
            val powerButtonLaunchEvents = MutableSharedFlow<PowerButtonLaunchEvent>()
            doReturn(powerButtonLaunchEvents).whenever(spyPowerInteractor).powerButtonLaunchEvents

            val localUnderTest = createUnderTest(powerInteractor = spyPowerInteractor)

            val currentSceneKey by collectLastValue(sceneInteractor.currentScene)
            localUnderTest.start()
            runCurrent()

            // GIVEN current scene is Lockscreen
            sceneInteractor.changeScene(Scenes.Lockscreen, "test setup")
            runCurrent()

            // GIVEN keyguard is enabled (so cannot wake directly to gone)
            kosmos.fakeKeyguardRepository.setKeyguardEnabledPerKeyguardService(true)
            runCurrent()

            // WHEN power button launch event LAUNCH_FROM_NOT_ENTERED is received
            powerButtonLaunchEvents.emit(PowerButtonLaunchEvent.LAUNCH_FROM_NOT_ENTERED)
            runCurrent()

            // THEN scene should transition to Occluded
            assertThat(currentSceneKey).isEqualTo(Scenes.Occluded)
        }

    @Test
    fun handlePowerState_powerButtonLaunch_alreadyInGone_ignored() =
        kosmos.runTest {
            val spyPowerInteractor = spy(kosmos.powerInteractor)
            val powerButtonLaunchEvents = MutableSharedFlow<PowerButtonLaunchEvent>()
            doReturn(powerButtonLaunchEvents).whenever(spyPowerInteractor).powerButtonLaunchEvents

            val localUnderTest = createUnderTest(powerInteractor = spyPowerInteractor)

            val currentSceneKey by collectLastValue(sceneInteractor.currentScene)
            localUnderTest.start()
            runCurrent()

            // GIVEN current scene is Gone
            sceneInteractor.changeScene(Scenes.Gone, "test setup")
            runCurrent()
            assertThat(currentSceneKey).isEqualTo(Scenes.Gone)

            // WHEN power button launch event LAUNCH_FROM_NOT_ENTERED is received
            powerButtonLaunchEvents.emit(PowerButtonLaunchEvent.LAUNCH_FROM_NOT_ENTERED)
            runCurrent()

            // THEN scene should remain Gone (not transition to Occluded)
            assertThat(currentSceneKey).isEqualTo(Scenes.Gone)
        }

    @Test
    fun handlePowerState_deviceGoesToSleep_transitionsToLockscreenAndHidesAltBouncer() =
        kosmos.runTest {
            val spyAlternateBouncerInteractor = spy(kosmos.alternateBouncerInteractor)
            val mockDismissCallbackRegistry = mock(DismissCallbackRegistry::class.java)

            val localUnderTest = createUnderTest(
                alternateBouncerInteractor = spyAlternateBouncerInteractor,
                dismissCallbackRegistry = mockDismissCallbackRegistry
            )

            val currentSceneKey by collectLastValue(sceneInteractor.currentScene)
            localUnderTest.start()
            runCurrent()

            // GIVEN device is awake and in Gone scene
            kosmos.powerInteractor.setAwakeForTest()
            sceneInteractor.changeScene(Scenes.Gone, "test setup")
            runCurrent()

            // WHEN device goes to sleep
            kosmos.powerInteractor.setAsleepForTest()
            runCurrent()

            // THEN alternate bouncer is hidden, dismiss is cancelled, and scene is Lockscreen
            verify(spyAlternateBouncerInteractor).hide()
            verify(mockDismissCallbackRegistry).notifyDismissCancelled()
            assertThat(currentSceneKey).isEqualTo(Scenes.Lockscreen)
        }

    @Test
    fun handlePowerState_deviceWakesUp_cannotWakeDirectlyToGone_restrictedMode_showsBouncer() =
        kosmos.runTest {
            val currentOverlays by collectLastValue(sceneInteractor.currentOverlays)
            underTest.start()
            runCurrent()

            // GIVEN device is asleep
            kosmos.powerInteractor.setAsleepForTest()
            runCurrent()

            // GIVEN keyguard is enabled (cannot wake directly to gone)
            kosmos.fakeKeyguardRepository.setKeyguardEnabledPerKeyguardService(true)
            // GIVEN restricted mode is active
            kosmos.fakeMobileConnectionsRepository.isAnySimSecure.value = true
            runCurrent()

            // WHEN device wakes up
            kosmos.powerInteractor.setAwakeForTest()
            runCurrent()

            // THEN bouncer overlay should be shown
            assertThat(currentOverlays).contains(Overlays.Bouncer)
        }

    @Test
    fun handlePowerState_wakesUp_cannotWakeDirectlyToGone_notDreaming_transitionsToOccluded() =
        kosmos.runTest {
            val mockOcclusionInteractor = mock(KeyguardOcclusionInteractor::class.java)
            whenever(mockOcclusionInteractor.isKeyguardOccluded).thenReturn(MutableStateFlow(true))

            val mockKeyguardInteractor = mock(KeyguardInteractor::class.java)
            whenever(mockKeyguardInteractor.isDreaming).thenReturn(MutableStateFlow(false))
            whenever(mockKeyguardInteractor.isAodAvailable).thenReturn(MutableStateFlow(false))

            val mockWakeDirectlyToGoneInteractor =
                mock(KeyguardWakeDirectlyToGoneInteractor::class.java)
            whenever(
                mockWakeDirectlyToGoneInteractor.shouldSuppressKeyguard
            ).thenReturn(MutableStateFlow(false))
            whenever(
                mockWakeDirectlyToGoneInteractor.canWakeDirectlyToGone
            ).thenReturn(MutableStateFlow(false))

            val mockAlternateBouncerInteractor = mock(AlternateBouncerInteractor::class.java)
            whenever(mockAlternateBouncerInteractor.isVisible).thenReturn(MutableStateFlow(false))

            val mockTrustInteractor = mock(TrustInteractor::class.java)
            whenever(mockTrustInteractor.isTrusted).thenReturn(MutableStateFlow(false))

            val mockDeviceEntryInteractor = mock(DeviceEntryInteractor::class.java)
            whenever(mockDeviceEntryInteractor.isUnlocked).thenReturn(MutableStateFlow(false))
            whenever(mockDeviceEntryInteractor.isDeviceEntered).thenReturn(MutableStateFlow(false))
            whenever(mockDeviceEntryInteractor.canSwipeToEnter).thenReturn(MutableStateFlow(false))

            val mockRestrictedModeInteractor = mock(RestrictedModeInteractor::class.java)
            whenever(mockRestrictedModeInteractor.isActive).thenReturn(MutableStateFlow(false))

            val localUnderTest = createUnderTest(
                occlusionInteractor = mockOcclusionInteractor,
                keyguardInteractor = mockKeyguardInteractor,
                wakeDirectlyToGoneInteractor = mockWakeDirectlyToGoneInteractor,
                alternateBouncerInteractor = mockAlternateBouncerInteractor,
                trustInteractor = mockTrustInteractor,
                deviceEntryInteractor = mockDeviceEntryInteractor,
                restrictedModeInteractor = mockRestrictedModeInteractor
            )

            val currentSceneKey by collectLastValue(sceneInteractor.currentScene)
            localUnderTest.start()
            runCurrent()

            // GIVEN device is asleep
            kosmos.powerInteractor.setAsleepForTest()
            runCurrent()

            // WHEN device wakes up
            kosmos.powerInteractor.setAwakeForTest()
            runCurrent()

            // THEN scene should transition to Occluded
            assertThat(currentSceneKey).isEqualTo(Scenes.Occluded)
        }

    @Test
    fun handlePowerState_shouldSuppressKeyguardAndCanWakeDirectlyToGone_transitionsToGone() =
        kosmos.runTest {
            val spyWakeDirectlyToGoneInteractor = spy(kosmos.keyguardWakeDirectlyToGoneInteractor)
            val shouldSuppressKeyguard = MutableStateFlow(false)
            val canWakeDirectlyToGone = MutableStateFlow(false)
            doReturn(
                shouldSuppressKeyguard
            ).whenever(spyWakeDirectlyToGoneInteractor).shouldSuppressKeyguard
            doReturn(
                canWakeDirectlyToGone
            ).whenever(spyWakeDirectlyToGoneInteractor).canWakeDirectlyToGone

            val localUnderTest =
                createUnderTest(wakeDirectlyToGoneInteractor = spyWakeDirectlyToGoneInteractor)

            val currentSceneKey by collectLastValue(sceneInteractor.currentScene)
            localUnderTest.start()
            runCurrent()

            // GIVEN current scene is Lockscreen
            sceneInteractor.changeScene(Scenes.Lockscreen, "test setup")
            runCurrent()

            // WHEN both shouldSuppressKeyguard and canWakeDirectlyToGone become true
            shouldSuppressKeyguard.value = true
            canWakeDirectlyToGone.value = true
            runCurrent()

            // THEN scene should transition to Gone
            assertThat(currentSceneKey).isEqualTo(Scenes.Gone)
        }

    @Test
    fun handleKeyguardEnabledness_keyguardDisabled_notInLockdown_notEntered_transitionsToGone() =
        kosmos.runTest {
            val currentSceneKey by collectLastValue(sceneInteractor.currentScene)
            underTest.start()
            runCurrent()

            // GIVEN current scene is Lockscreen
            sceneInteractor.changeScene(Scenes.Lockscreen, "test setup")
            runCurrent()

            // GIVEN device is not in lockdown and not entered (default states)
            // WHEN keyguard is disabled
            kosmos.fakeKeyguardRepository.setKeyguardEnabledPerKeyguardService(false)
            runCurrent()

            // THEN scene should transition to Gone
            assertThat(currentSceneKey).isEqualTo(Scenes.Gone)
        }

    @Test
    fun notifyKeyguardDismissCancelledCallbacks_bouncerRemovedAndNotUnlocked_notifies() =
        kosmos.runTest {
            val mockDismissCallbackRegistry = mock(DismissCallbackRegistry::class.java)
            val localUnderTest =
                createUnderTest(dismissCallbackRegistry = mockDismissCallbackRegistry)

            localUnderTest.start()
            runCurrent()

            // GIVEN device is locked and on Lockscreen
            sceneInteractor.changeScene(Scenes.Lockscreen, "test setup")
            runCurrent()

            // GIVEN Bouncer overlay is showing
            sceneInteractor.showOverlay(Overlays.Bouncer, "test setup")
            runCurrent()

            // WHEN Bouncer overlay is hidden
            sceneInteractor.hideOverlay(Overlays.Bouncer, "test hide")
            runCurrent()

            // THEN dismiss callback registry should be notified
            verify(mockDismissCallbackRegistry).notifyDismissCancelled()
        }

    @Test
    fun lockWhenDeviceBecomesUntrusted_wasTrustedBecomesUntrusted_deviceNotEntered_locks() =
        kosmos.runTest {
            val spyTrustInteractor = spy(kosmos.trustInteractor)
            val isTrustedFlow = MutableStateFlow(true) // Start trusted
            doReturn(isTrustedFlow).whenever(spyTrustInteractor).isTrusted

            val spyDeviceEntryInteractor = spy(kosmos.deviceEntryInteractor)
            val localUnderTest = createUnderTest(
                trustInteractor = spyTrustInteractor,
                deviceEntryInteractor = spyDeviceEntryInteractor
            )

            localUnderTest.start()
            runCurrent()

            // WHEN device becomes untrusted
            isTrustedFlow.value = false
            runCurrent()

            // THEN device entry interactor should lock the device
            verify(
                spyDeviceEntryInteractor
            ).tryLockNow("Exited trusted environment while not device not entered", true)
        }

    @Test
    fun keyguardShowWhenAwake_timeout_notOccludedOrDreaming_transitionsToLockscreen() =
        kosmos.runTest {
            val spyKeyguardShowWhileAwakeInteractor = spy(kosmos.keyguardShowWhileAwakeInteractor)
            val showWhileAwakeEvents = MutableSharedFlow<ShowWhileAwakeReason>()
            doReturn(
                showWhileAwakeEvents
            ).whenever(spyKeyguardShowWhileAwakeInteractor).showWhileAwakeEvents

            val spyDeviceEntryInteractor = spy(kosmos.deviceEntryInteractor)
            val localUnderTest = createUnderTest(
                keyguardShowWhileAwakeInteractor = spyKeyguardShowWhileAwakeInteractor,
                deviceEntryInteractor = spyDeviceEntryInteractor
            )

            val currentSceneKey by collectLastValue(sceneInteractor.currentScene)
            localUnderTest.start()
            runCurrent()

            // GIVEN keyguard is enabled
            kosmos.fakeKeyguardRepository.setKeyguardEnabledPerKeyguardService(true)
            // GIVEN current scene is Gone
            sceneInteractor.changeScene(Scenes.Gone, "test setup")
            runCurrent()

            // WHEN keyguard timeout event is received
            showWhileAwakeEvents.emit(ShowWhileAwakeReason.KEYGUARD_TIMEOUT_WHILE_SCREEN_ON)
            runCurrent()

            // THEN device should be locked and transitioned to Lockscreen
            verify(spyDeviceEntryInteractor).tryLockNow(
                "Screen timed out or WM#lockNow() called", false)
            assertThat(currentSceneKey).isEqualTo(Scenes.Lockscreen)
        }

    private fun createUnderTest(
        deviceUnlockedInteractor: DeviceUnlockedInteractor = kosmos.deviceUnlockedInteractor,
        deviceEntryInteractor: DeviceEntryInteractor = kosmos.deviceEntryInteractor,
        powerInteractor: PowerInteractor = kosmos.powerInteractor,
        wakeDirectlyToGoneInteractor: KeyguardWakeDirectlyToGoneInteractor = kosmos
            .keyguardWakeDirectlyToGoneInteractor,
        keyguardShowWhileAwakeInteractor: KeyguardShowWhileAwakeInteractor = kosmos
            .keyguardShowWhileAwakeInteractor,
        alternateBouncerInteractor: AlternateBouncerInteractor = kosmos.alternateBouncerInteractor,
        dismissCallbackRegistry: DismissCallbackRegistry = kosmos.dismissCallbackRegistry,
        trustInteractor: TrustInteractor = kosmos.trustInteractor,
        occlusionInteractor: KeyguardOcclusionInteractor = kosmos.keyguardOcclusionInteractor,
        keyguardInteractor: KeyguardInteractor = kosmos.keyguardInteractor,
        restrictedModeInteractor: RestrictedModeInteractor = kosmos.restrictedModeInteractor,
    ) = CarBouncerSceneContainerStartable(
        sceneInteractor = kosmos.sceneInteractor,
        deviceUnlockedInteractor = deviceUnlockedInteractor,
        authenticationInteractor = kosmos.authenticationInteractor,
        bootInteractor = kosmos.onBootTransitionInteractor,
        windowManagerLockscreenVisibilityManager = wmlvm,
        deviceEntryInteractor = deviceEntryInteractor,
        restrictedModeInteractor = restrictedModeInteractor,
        occlusionInteractor = occlusionInteractor,
        powerInteractor = powerInteractor,
        wakeDirectlyToGoneInteractor = wakeDirectlyToGoneInteractor,
        keyguardInteractor = keyguardInteractor,
        keyguardEnabledInteractor = kosmos.keyguardEnabledInteractor,
        keyguardShowWhileAwakeInteractor = keyguardShowWhileAwakeInteractor,
        alternateBouncerInteractor = alternateBouncerInteractor,
        dismissCallbackRegistry = dismissCallbackRegistry,
        trustInteractor = trustInteractor,
        scope = testScope.backgroundScope,
    )
}
