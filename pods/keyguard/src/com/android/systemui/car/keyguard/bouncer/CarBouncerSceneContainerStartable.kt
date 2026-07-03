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

import android.util.Log
import com.android.compose.animation.scene.SceneKey
import com.android.systemui.CoreStartable
import com.android.systemui.authentication.domain.interactor.AuthenticationInteractor
import com.android.systemui.bouncer.domain.interactor.AlternateBouncerInteractor
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.dagger.qualifiers.Application
import com.android.systemui.deviceentry.domain.interactor.DeviceEntryInteractor
import com.android.systemui.deviceentry.domain.interactor.DeviceUnlockedInteractor
import com.android.systemui.deviceentry.domain.interactor.RestrictedModeInteractor
import com.android.systemui.keyguard.DismissCallbackRegistry
import com.android.systemui.keyguard.WindowManagerLockscreenVisibilityManager
import com.android.systemui.keyguard.domain.interactor.KeyguardEnabledInteractor
import com.android.systemui.keyguard.domain.interactor.KeyguardInteractor
import com.android.systemui.keyguard.domain.interactor.KeyguardOcclusionInteractor
import com.android.systemui.keyguard.domain.interactor.KeyguardShowWhileAwakeInteractor
import com.android.systemui.keyguard.domain.interactor.KeyguardWakeDirectlyToGoneInteractor
import com.android.systemui.keyguard.domain.interactor.ShowWhileAwakeReason
import com.android.systemui.keyguard.domain.interactor.TrustInteractor
import com.android.systemui.keyguard.domain.model.OcclusionStateModel
import com.android.systemui.keyguard.shared.DriveDreamStateFromOcclusion
import com.android.systemui.power.data.model.PowerButtonLaunchEvent
import com.android.systemui.power.domain.interactor.PowerInteractor
import com.android.systemui.scene.domain.interactor.LegacySceneInteractor
import com.android.systemui.scene.domain.interactor.OnBootTransitionInteractor
import com.android.systemui.scene.domain.interactor.SceneInteractor
import com.android.systemui.scene.shared.flag.SceneContainerFlag
import com.android.systemui.scene.shared.model.Overlays
import com.android.systemui.scene.shared.model.Scenes
import com.android.systemui.util.kotlin.pairwise
import com.android.systemui.util.kotlin.sample
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@SysUISingleton
class CarBouncerSceneContainerStartable @Inject constructor(
    private val sceneInteractor: LegacySceneInteractor,
    private val deviceUnlockedInteractor: DeviceUnlockedInteractor,
    private val authenticationInteractor: AuthenticationInteractor,
    private val bootInteractor: OnBootTransitionInteractor,
    private val windowManagerLockscreenVisibilityManager: WindowManagerLockscreenVisibilityManager,
    private val deviceEntryInteractor: DeviceEntryInteractor,
    private val restrictedModeInteractor: RestrictedModeInteractor,
    private val occlusionInteractor: KeyguardOcclusionInteractor,
    private val powerInteractor: PowerInteractor,
    private val wakeDirectlyToGoneInteractor: KeyguardWakeDirectlyToGoneInteractor,
    private val keyguardInteractor: KeyguardInteractor,
    private val keyguardEnabledInteractor: KeyguardEnabledInteractor,
    private val keyguardShowWhileAwakeInteractor: KeyguardShowWhileAwakeInteractor,
    private val alternateBouncerInteractor: AlternateBouncerInteractor,
    private val dismissCallbackRegistry: DismissCallbackRegistry,
    private val trustInteractor: TrustInteractor,
    @Application private val scope: CoroutineScope,
) : CoreStartable {

    override fun start() {
        if (!SceneContainerFlag.isEnabled) {
            return
        }
        maybeShowLockscreenOnStart()
        hydrateVisibility()
        automaticallySwitchScenes()
        handleKeyguardEnabledness()
        notifyKeyguardDismissCancelledCallbacks()
        lockWhenDeviceBecomesUntrusted()
        lockWhenKeyguardShowWhenAwake()
    }

    private fun maybeShowLockscreenOnStart() {
        // This needs to happen immediately upon start(), we can't wait for onSystemReady,
        // onBootCompleted, or any more reasonable events, since otherwise unlocked app content
        // may be visible during boot. Once those events come through, the
        // WindowManagerLockscreenVisibilityViewModel will take over.
        windowManagerLockscreenVisibilityManager.setLockscreenShowing(
            bootInteractor.showLockscreenOnBoot(),
            "initial lockscreen visibility on start()",
        )
    }

    /**
     * Updates states in [SceneInteractor] that it needs to calculate the visibility of the scene
     * container.
     */
    private fun hydrateVisibility() {
        scope.launch {
            coroutineScope {
                reportEvents(deviceUnlockedInteractor.deviceUnlockStatus) {
                    SceneInteractor.Event.DeviceUnlockChange(it.isUnlocked)
                }
            }
        }
    }

    /** Switches between scenes based on ever-changing application state. */
    private fun automaticallySwitchScenes() {
        handleBouncerHiding()
        handleRestrictedMode()
        handleDeviceEntry()
        handlePowerState()
    }

    private fun handleBouncerHiding() {
        scope.launch {
            repeatWhen(
                condition =
                    authenticationInteractor
                        .authenticationMethod
                        .map { !it.isSecure }
                        .distinctUntilChanged()
            ) {
                sceneInteractor.hideOverlay(
                    overlay = Overlays.Bouncer,
                    loggingReason = "Authentication method changed to a non-secure one.",
                )
            }
        }
    }

    /** Restricted mode forces the bouncer overlay to show. One use case is a sim-locked device. */
    private fun handleRestrictedMode() {
        scope.launch {
            restrictedModeInteractor.isActive.collect { isActive ->
                val unlockStatus = deviceUnlockedInteractor.deviceUnlockStatus.value
                when {
                    isActive -> {
                        sceneInteractor.changeScene(
                            Scenes.Lockscreen,
                            "SIM unlock required"
                        )
                        sceneInteractor.showOverlay(
                            overlay = Overlays.Bouncer,
                            loggingReason = "Need to authenticate in restricted mode.",
                        )
                    }
                    unlockStatus.isUnlocked &&
                            deviceEntryInteractor.canSwipeToEnter.value == false -> {
                        val loggingReason =
                            "All SIM cards unlocked and device already unlocked and" +
                                    " lockscreen doesn't require a swipe to dismiss."
                        sceneInteractor.changeScene(Scenes.Gone, loggingReason)
                    }
                    else -> {
                        val loggingReason =
                            "All SIM cards unlocked and device still locked" +
                                    " or lockscreen still requires a swipe to dismiss."
                        sceneInteractor.changeScene(
                            Scenes.Lockscreen,
                            loggingReason,
                        )
                    }
                }
            }
        }
    }

    private fun handleDeviceEntry() {
        deviceEntryInteractor.handleDeviceUnlockStatusChange()
        deviceEntryInteractor.handleDeviceEntryFromBiometricWhenAlreadyUnlocked()
        deviceEntryInteractor.handleDeviceEntryMetricsLogging()
    }

    private fun handlePowerState() {
        scope.launch {
            powerInteractor.powerButtonLaunchEvents.collect {
                if (
                    sceneInteractor.transitionState.currentScene == Scenes.Gone ||
                    sceneInteractor.transitionState.isTransitioning(to = Scenes.Gone)
                ) {
                    // Some other flows have already decided to move to Gone, so never go back to
                    // Occluded
                    Log.i(TAG, "Ignoring powerButtonLaunchEvent. Already switching to or in Gone")
                    return@collect
                }

                // If we were entered when the gesture started, we can unlock and return to Gone. We
                // also should do this if we launched while not entered, but can wake directly to
                // Gone (we should never end up Occluded in this case).
                if (
                    it == PowerButtonLaunchEvent.LAUNCH_FROM_ENTERED ||
                    wakeDirectlyToGoneInteractor.canWakeDirectlyToGone.value
                ) {
                    if (
                        deviceUnlockedInteractor.unlockNowForPowerButtonGesture(
                            "double-tap power gesture while asleep/waking from entered"
                        )
                    ) {
                        sceneInteractor.changeScene(
                            Scenes.Gone,
                            "double-tap power gesture"
                        )
                    }
                } else if (it == PowerButtonLaunchEvent.LAUNCH_FROM_NOT_ENTERED) {
                    sceneInteractor.changeScene(
                        Scenes.Occluded,
                        "double tap power while not entered when going to sleep",
                    )
                }
            }
        }
        scope.launch {
            powerInteractor.isAsleep.collect { isAsleep ->
                if (isAsleep) {
                    alternateBouncerInteractor.hide()
                    dismissCallbackRegistry.notifyDismissCancelled()
                    val isAodAvailable = keyguardInteractor.isAodAvailable.value

                    sceneInteractor.changeScene(
                        Scenes.Lockscreen,
                        "device is starting to sleep"
                    )
                } else {
                    if (wakeDirectlyToGoneInteractor.canWakeDirectlyToGone.value) {
                        sceneInteractor.changeScene(
                            Scenes.Gone,
                            "device is waking up while we can wake directly to gone"
                        )
                    } else if (restrictedModeInteractor.isActive.value) {
                        sceneInteractor.showOverlay(
                            overlay = Overlays.Bouncer,
                            loggingReason = "device is starting to wake up in restricted mode",
                        )
                    } else if (
                        occlusionInteractor.isKeyguardOccluded.value &&
                        !keyguardInteractor.isDreaming.value
                    ) {
                        sceneInteractor.changeScene(
                            Scenes.Occluded,
                            "device is waking up while occluded",
                        )
                    }
                }
            }
        }

        scope.launch {
            // Mainly used for tests that are frequently changing keyguard enabled state. There is a
            // race condition on wake up, where checks for keyguard enablement happen on background
            // threads that lead to calls to
            // wakeDirectlyToGoneInteractor.canWakeDirectlyToGone.value retrieving the value too
            // early. See [KeyguardEnabledInteractor#isKeyguardEnabledForUser].
            combine(
                wakeDirectlyToGoneInteractor.shouldSuppressKeyguard,
                wakeDirectlyToGoneInteractor.canWakeDirectlyToGone,
                ::Pair,
            )
                .collect { (shouldSuppressKeyguard, canWakeDirectlyToGone) ->
                    if (shouldSuppressKeyguard && canWakeDirectlyToGone) {
                        sceneInteractor.changeScene(
                            Scenes.Gone,
                            "keyguard disabled and can wake to gone"
                        )
                    }
                }
        }
    }

    private fun handleKeyguardEnabledness() {
        // Automatically switches scenes when keyguard is enabled or disabled, as needed.
        scope.launch {
            keyguardEnabledInteractor.isKeyguardEnabled
                .filter { enabled -> !enabled }
                .sample(deviceUnlockedInteractor.isInLockdown)
                .collect { inLockdown ->
                    if (!inLockdown && !deviceEntryInteractor.isDeviceEntered.value) {
                        sceneInteractor.changeScene(Scenes.Gone, "Keyguard was disabled")
                    }
                }
        }
    }

    private fun notifyKeyguardDismissCancelledCallbacks() {
        scope.launch {
            combine(deviceEntryInteractor.isUnlocked, sceneInteractor.currentOverlays.pairwise()) {
                    isUnlocked,
                    overlayChange ->
                val difference = overlayChange.previousValue - overlayChange.newValue
                !isUnlocked &&
                        sceneInteractor.currentScene.value != Scenes.Gone &&
                        Overlays.Bouncer in difference
            }
                .collect { notifyKeyguardDismissCancelled ->
                    if (notifyKeyguardDismissCancelled) {
                        dismissCallbackRegistry.notifyDismissCancelled()
                    }
                }
        }
    }

    private fun lockWhenDeviceBecomesUntrusted() {
        scope.launch {
            trustInteractor.isTrusted.pairwise().collect { (wasTrusted, isTrusted) ->
                if (wasTrusted && !isTrusted && !deviceEntryInteractor.isDeviceEntered.value) {
                    deviceEntryInteractor.tryLockNow(
                        "Exited trusted environment while not device not entered",
                        true,
                    )
                }
            }
        }
    }

    private fun lockWhenKeyguardShowWhenAwake() {
        scope.launch {
            keyguardShowWhileAwakeInteractor.showWhileAwakeEvents
                .filter {
                    it == ShowWhileAwakeReason.KEYGUARD_TIMEOUT_WHILE_SCREEN_ON ||
                            it == ShowWhileAwakeReason.KEYGUARD_REENABLED
                }
                .collect { reason ->
                    // If keyguard is enabled, lock and switch to Lockscreen scene if needed.
                    // If it's not enabled, it'll be re-shown when it's enabled again.
                    if (keyguardEnabledInteractor.isKeyguardEnabled.value) {
                        deviceEntryInteractor.tryLockNow(
                            "Screen timed out or WM#lockNow() called",
                            false
                        )

                        val isOccludedOrDreaming =
                            if (DriveDreamStateFromOcclusion.isEnabled) {
                                getOcclusionTargetScene(
                                    occlusionInteractor.occlusionState.value,
                                ) != null
                            } else {
                                val dreamingNotDozing = keyguardInteractor.isDreamingNotDozing.value
                                val isOccluded = occlusionInteractor.isKeyguardOccluded.value
                                dreamingNotDozing || isOccluded
                            }

                        val needsToSwitchToLockscreen =
                            when {
                                isOccludedOrDreaming -> {
                                    // Dreaming or occluded. In this case, DreamStartable or
                                    // handleOcclusionAndDreaming will take us to Scenes.Dream or
                                    // Scenes.Occluded. There's no need to switch to
                                    // Scenes.Lockscreen.
                                    false
                                }
                                sceneInteractor.transitionState.currentScene == Scenes.Communal -> {
                                    // If on Communal (e.g. Glanceable Hub), we should remain there
                                    // when locking the device.
                                    false
                                }
                                else -> true
                            }

                        if (needsToSwitchToLockscreen) {
                            // If keyguard was re-enabled, show instantly for security purposes.
                            sceneInteractor.changeScene(
                                Scenes.Lockscreen,
                                "Not dreaming/occluded, and $reason"
                            )
                        }
                    }
                }
        }
    }

    private fun getOcclusionTargetScene(
        occlusionState: OcclusionStateModel,
    ): SceneKey? {
        // Use showWhenLocked activity info instead of OcclusionStateModel here to also handle the
        // case where the dream is showing and the device is unlocked / keyguard is not showing.
        val isAppOccluded = occlusionState == OcclusionStateModel.APP

        return when {
            isAppOccluded -> Scenes.Occluded
            else -> null
        }
    }

    private fun <T> CoroutineScope.reportEvents(
        from: Flow<T>,
        eventBuilder: (T) -> SceneInteractor.Event,
    ) {
        launch { from.collect { sceneInteractor.handleEvent(eventBuilder(it)) } }
    }

    private suspend fun repeatWhen(condition: Flow<Boolean>, block: suspend () -> Unit) {
        condition.distinctUntilChanged().collectLatest { conditionMet ->
            if (conditionMet) {
                block()
            }
        }
    }

    companion object {
        private const val TAG = "CarBouncerSceneContainerStartable"
    }
}
