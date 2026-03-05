/*
 * Copyright (C) 2020 The Android Open Source Project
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

package com.android.providers.media;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.test.InstrumentationRegistry;
import androidx.test.filters.SdkSuppress;
import androidx.test.runner.AndroidJUnit4;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * We already have solid coverage of this logic in {@code CtsMediaProviderTestCases},
 * but the coverage system currently doesn't measure that, so we add the bare
 * minimum local testing here to convince the tooling that it's covered.
 */
@RunWith(AndroidJUnit4.class)
public class CacheClearingActivityTest {
    private static final long ACTIVITY_LAUNCH_TIMEOUT_MILLIS = 3000L;
    private Instrumentation mInstrumentation;
    private UiAutomation mUiAutomation;
    private Context mContext;

    @Before
    public void setUp() {
        mInstrumentation = InstrumentationRegistry.getInstrumentation();
        mContext = mInstrumentation.getContext();
        mUiAutomation = mInstrumentation.getUiAutomation();
    }

    @After
    public void tearDown() {
        // Clean up permissions after every test
        mUiAutomation.dropShellPermissionIdentity();
    }

    /**
     * Verifies the standard use case: when an authorized app launches the activity
     * expecting a result, the activity successfully identifies the caller and remains open.
     */
    @Test
    public void testLaunchForResult_validCaller_activityRemainsOpen() {
        mUiAutomation.adoptShellPermissionIdentity(
                android.Manifest.permission.MANAGE_EXTERNAL_STORAGE);

        // Start the helper activity (GetResultActivity).
        final Intent intent = new Intent(mContext, GetResultActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        final GetResultActivity launcher = (GetResultActivity) mInstrumentation.startActivitySync(
                intent);

        Instrumentation.ActivityMonitor monitor = new Instrumentation.ActivityMonitor(
                CacheClearingActivity.class.getName(), null, false);
        mInstrumentation.addMonitor(monitor);

        Activity activity = null;

        try {
            mInstrumentation.waitForIdleSync();
            launcher.clearResult();

            // Have the helper launch CacheClearingActivity for a result.
            mInstrumentation.runOnMainSync(() -> {
                launcher.startActivityForResult(createIntent(mContext), 42);
            });

            // ActivityMonitor catches the launch instantly without arbitrary sleeps
            activity = monitor.waitForActivityWithTimeout(ACTIVITY_LAUNCH_TIMEOUT_MILLIS);
            assertNotNull("CacheClearingActivity did not start", activity);

            // Wait for idle to ensure onCreate has finished.
            mInstrumentation.waitForIdleSync();

            // Verify the activity is still running.
            assertFalse("Activity finished unexpectedly",
                    activity.isFinishing() || activity.isDestroyed());

        } finally {
            mInstrumentation.removeMonitor(monitor);
            cleanupActivity(activity);
            cleanupActivity(launcher);
        }
    }

    /**
     * Verifies that an unprivileged app cannot bypass permission checks by using
     * FLAG_ACTIVITY_FORWARD_RESULT to spoof its identity. The activity must
     * identify the true launcher and immediately finish.
     */
    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    public void testLaunchWithForwardResult_unauthorizedCaller_activityFinishes() {
        // Start the proxy/helper activity
        final Intent intent = new Intent(mContext, GetResultActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        final GetResultActivity launcher = (GetResultActivity) mInstrumentation.startActivitySync(
                intent);

        Instrumentation.ActivityMonitor monitor = new Instrumentation.ActivityMonitor(
                CacheClearingActivity.class.getName(), null, false);
        mInstrumentation.addMonitor(monitor);

        Activity activity = null;

        try {
            mInstrumentation.waitForIdleSync();

            // The proxy attempts to launch CacheClearingActivity using the spoofing flag
            mInstrumentation.runOnMainSync(() -> {
                Intent exploitIntent = createIntent(mContext);
                // Add the vulnerability flag to attempt spoofing the caller identity
                exploitIntent.addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT);

                launcher.startActivity(exploitIntent);
            });

            // Monitor intercepts the activity creation instantly
            activity = monitor.waitForActivityWithTimeout(ACTIVITY_LAUNCH_TIMEOUT_MILLIS);
            assertNotNull("CacheClearingActivity was not launched", activity);

            // Verify the mitigation worked.
            assertTrue(
                    "Security Vulnerability: Activity should be finishing due to permission denial",
                    activity.isFinishing() || activity.isDestroyed()
            );

        } finally {
            mInstrumentation.removeMonitor(monitor);
            cleanupActivity(activity);
            cleanupActivity(launcher);
        }
    }

    private void cleanupActivity(Activity activity) {
        if (activity != null && !activity.isFinishing() && !activity.isDestroyed()) {
            activity.finish();
        }
    }

    private static Intent createIntent(Context context) {
        // Target the CacheClearingActivity in the provider package using the injected Context
        return new Intent(context, CacheClearingActivity.class);
    }
}