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

package com.android.systemui.car.wm;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.app.ActivityManager;
import android.car.Car;
import android.car.feature.Flags;
import android.content.Context;
import android.content.pm.PackageManager;
import android.platform.test.annotations.DisableFlags;
import android.platform.test.annotations.EnableFlags;
import android.platform.test.flag.junit.SetFlagsRule;
import android.testing.AndroidTestingRunner;
import android.window.DisplayAreaInfo;
import android.window.WindowContainerToken;
import android.window.WindowContainerTransaction;

import androidx.test.filters.SmallTest;

import com.android.systemui.CarSysuiTestCase;
import com.android.systemui.car.CarServiceProvider;
import com.android.systemui.car.CarSystemUiTest;
import com.android.systemui.car.flags.FlagManager;
import com.android.systemui.dump.DumpManager;
import com.android.wm.shell.RootTaskDisplayAreaOrganizer;
import com.android.wm.shell.ShellTaskOrganizer;
import com.android.wm.shell.common.ShellExecutor;
import com.android.wm.shell.common.SyncTransactionQueue;
import com.android.wm.shell.taskview.TaskViewTransitions;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.mockito.stubbing.Answer;

import java.util.Optional;

@CarSystemUiTest
@RunWith(AndroidTestingRunner.class)
@SmallTest
public class CarSystemUIProxyImplTest extends CarSysuiTestCase {

    private static final int TASK_ID = 123;
    private static final int DISPLAY_ID = 456;

    private CarSystemUIProxyImpl mCarSystemUIProxyImpl;

    @Mock private Context mContext;
    @Mock private FlagManager mFlagManager;
    @Mock private CarServiceProvider mCarServiceProvider;
    @Mock private SyncTransactionQueue mSyncQueue;
    @Mock private ShellTaskOrganizer mTaskOrganizer;
    @Mock private RootTaskDisplayAreaOrganizer mRootTaskDisplayAreaOrganizer;
    @Mock private TaskViewTransitions mTaskViewTransitions;
    @Mock private DumpManager mDumpManager;
    @Mock private ShellExecutor mMainExecutor;

    @Rule
    public final SetFlagsRule mSetFlagsRule = new SetFlagsRule();

    @Before
    public void setUp() {
        MockitoAnnotations.initMocks(this);

        when(mContext.checkCallingPermission(Car.PERMISSION_MANAGE_CAR_SYSTEM_UI))
                .thenReturn(PackageManager.PERMISSION_GRANTED);

        // Make mMainExecutor execute runnables immediately
        doAnswer((Answer<Void>) invocation -> {
            Runnable runnable = invocation.getArgument(0);
            runnable.run();
            return null;
        }).when(mMainExecutor).execute(any(Runnable.class));

        mCarSystemUIProxyImpl = new CarSystemUIProxyImpl(
                mContext,
                mFlagManager,
                mCarServiceProvider,
                mSyncQueue,
                mTaskOrganizer,
                mRootTaskDisplayAreaOrganizer,
                mTaskViewTransitions,
                mDumpManager,
                mMainExecutor,
                Optional.empty()
        );
    }

    @Test
    @EnableFlags(Flags.FLAG_MOVE_TASK_TO_DISPLAY)
    public void moveTaskToDisplay_taskNotFound_logsErrorAndReturns() {
        when(mTaskOrganizer.getRunningTaskInfo(TASK_ID)).thenReturn(null);

        mCarSystemUIProxyImpl.moveTaskToDisplay(TASK_ID, DISPLAY_ID);

        verify(mRootTaskDisplayAreaOrganizer, never()).registerListener(anyInt(), any());
        verify(mSyncQueue, never()).queue(any(WindowContainerTransaction.class));
    }

    @Test
    @EnableFlags(Flags.FLAG_MOVE_TASK_TO_DISPLAY)
    public void moveTaskToDisplay_tdaReady_reparentsImmediatelyAndCancelsTimeout() {
        ActivityManager.RunningTaskInfo taskInfo = new ActivityManager.RunningTaskInfo();
        WindowContainerToken taskToken = mock(WindowContainerToken.class);
        taskInfo.token = taskToken;
        when(mTaskOrganizer.getRunningTaskInfo(TASK_ID)).thenReturn(taskInfo);

        // Stub registerListener to call onDisplayAreaAppeared synchronously
        WindowContainerToken daToken = mock(WindowContainerToken.class);
        DisplayAreaInfo daInfo = new DisplayAreaInfo(daToken, DISPLAY_ID, 0);
        doAnswer((Answer<Void>) invocation -> {
            RootTaskDisplayAreaOrganizer.RootTaskDisplayAreaListener listener =
                    invocation.getArgument(1);
            listener.onDisplayAreaAppeared(daInfo);
            return null;
        }).when(mRootTaskDisplayAreaOrganizer).registerListener(eq(DISPLAY_ID), any());

        mCarSystemUIProxyImpl.moveTaskToDisplay(TASK_ID, DISPLAY_ID);

        // Verify reparented
        verify(mSyncQueue).queue(any(WindowContainerTransaction.class));

        // Verify timeout scheduled and then removed
        ArgumentCaptor<Runnable> timeoutCaptor = ArgumentCaptor.forClass(Runnable.class);
        verify(mMainExecutor).executeDelayed(timeoutCaptor.capture(), eq(5000L));
        verify(mMainExecutor).removeCallbacks(eq(timeoutCaptor.getValue()));
        verify(mRootTaskDisplayAreaOrganizer).unregisterListener(eq(DISPLAY_ID), any());
    }

    @Test
    @EnableFlags(Flags.FLAG_MOVE_TASK_TO_DISPLAY)
    public void moveTaskToDisplay_tdaNotReady_reparentsLaterAndCancelsTimeout() {
        ActivityManager.RunningTaskInfo taskInfo = new ActivityManager.RunningTaskInfo();
        WindowContainerToken taskToken = mock(WindowContainerToken.class);
        taskInfo.token = taskToken;
        when(mTaskOrganizer.getRunningTaskInfo(TASK_ID)).thenReturn(taskInfo);

        mCarSystemUIProxyImpl.moveTaskToDisplay(TASK_ID, DISPLAY_ID);

        // Verify listener registered
        ArgumentCaptor<RootTaskDisplayAreaOrganizer.RootTaskDisplayAreaListener> listenerCaptor =
                ArgumentCaptor.forClass(
                        RootTaskDisplayAreaOrganizer.RootTaskDisplayAreaListener.class);
        verify(mRootTaskDisplayAreaOrganizer)
                .registerListener(eq(DISPLAY_ID), listenerCaptor.capture());
        verify(mSyncQueue, never()).queue(any());

        // Verify timeout scheduled
        ArgumentCaptor<Runnable> timeoutCaptor = ArgumentCaptor.forClass(Runnable.class);
        verify(mMainExecutor).executeDelayed(timeoutCaptor.capture(), eq(5000L));

        // Simulate TDA appearing
        RootTaskDisplayAreaOrganizer.RootTaskDisplayAreaListener listener =
                listenerCaptor.getValue();
        WindowContainerToken daToken = mock(WindowContainerToken.class);
        DisplayAreaInfo daInfo = new DisplayAreaInfo(daToken, DISPLAY_ID, 0);
        listener.onDisplayAreaAppeared(daInfo);

        // Verify reparented
        verify(mSyncQueue).queue(any(WindowContainerTransaction.class));
        // Verify listener unregistered and timeout canceled
        verify(mRootTaskDisplayAreaOrganizer).unregisterListener(eq(DISPLAY_ID), eq(listener));
        verify(mMainExecutor).removeCallbacks(eq(timeoutCaptor.getValue()));
    }

    @Test
    @EnableFlags(Flags.FLAG_MOVE_TASK_TO_DISPLAY)
    public void moveTaskToDisplay_tdaNotReady_timesOut() {
        ActivityManager.RunningTaskInfo taskInfo = new ActivityManager.RunningTaskInfo();
        WindowContainerToken taskToken = mock(WindowContainerToken.class);
        taskInfo.token = taskToken;
        when(mTaskOrganizer.getRunningTaskInfo(TASK_ID)).thenReturn(taskInfo);

        mCarSystemUIProxyImpl.moveTaskToDisplay(TASK_ID, DISPLAY_ID);

        // Verify listener registered
        ArgumentCaptor<RootTaskDisplayAreaOrganizer.RootTaskDisplayAreaListener> listenerCaptor =
                ArgumentCaptor.forClass(
                        RootTaskDisplayAreaOrganizer.RootTaskDisplayAreaListener.class);
        verify(mRootTaskDisplayAreaOrganizer)
                .registerListener(eq(DISPLAY_ID), listenerCaptor.capture());

        // Verify timeout scheduled
        ArgumentCaptor<Runnable> timeoutCaptor = ArgumentCaptor.forClass(Runnable.class);
        verify(mMainExecutor).executeDelayed(timeoutCaptor.capture(), eq(5000L));

        // Trigger timeout
        timeoutCaptor.getValue().run();

        // Verify listener unregistered
        verify(mRootTaskDisplayAreaOrganizer)
                .unregisterListener(eq(DISPLAY_ID), eq(listenerCaptor.getValue()));
        // Verify NO reparenting happened
        verify(mSyncQueue, never()).queue(any());
    }

    @Test
    @DisableFlags(Flags.FLAG_MOVE_TASK_TO_DISPLAY)
    public void moveTaskToDisplay_flagDisabled_doesNothing() {
        mCarSystemUIProxyImpl.moveTaskToDisplay(TASK_ID, DISPLAY_ID);

        verify(mTaskOrganizer, never()).getRunningTaskInfo(anyInt());
        verify(mSyncQueue, never()).queue(any());
    }
}
