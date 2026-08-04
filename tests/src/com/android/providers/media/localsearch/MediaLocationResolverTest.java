/*
 * Copyright (C) 2025 The Android Open Source Project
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

package com.android.providers.media.localsearch;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.content.Context;
import android.platform.test.annotations.RequiresFlagsEnabled;
import android.platform.test.flag.junit.CheckFlagsRule;
import android.platform.test.flag.junit.DeviceFlagsValueProvider;

import androidx.test.InstrumentationRegistry;
import androidx.test.runner.AndroidJUnit4;

import com.android.providers.media.IsolatedContext;
import com.android.providers.media.flags.Flags;
import com.android.providers.media.localsearch.MediaLocationResolver.LocationLabelInfo;
import com.android.providers.media.localsearch.MediaLocationResolver.MediaLocationInfo;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@RunWith(AndroidJUnit4.class)
@RequiresFlagsEnabled(Flags.FLAG_ENABLE_LOCATION_PROCESSING_FOR_SEARCH)
public class MediaLocationResolverTest {
    @Rule
    public final CheckFlagsRule mCheckFlagsRule = DeviceFlagsValueProvider.createCheckFlagsRule();

    private static final long TEST_URI_ID = 1;
    private static final long TEST_GEN_MODIFIED = 100;
    private static final double TEST_LAT = 37.422;
    private static final double TEST_LONG = -122.084;

    private Context mContext;
    private MediaLocationResolver mLocationResolver;

    @Before
    public void setUp() {
        final Context context = InstrumentationRegistry.getTargetContext();
        mContext = new IsolatedContext(context, "test", false);
        // Create the resolver using the static factory method
        Optional<MediaLocationResolver> resolver =
                MediaLocationResolver.getMediaLocationResolver(mContext);

        // Skip tests if the resolver cannot be created (e.g., Geocoder not present, flag off)
        assumeTrue(resolver.isPresent());
        mLocationResolver = resolver.get();
    }

    /**
     * Tests the internal logic for invalid coordinates.
     * This should NOT make a network call and should be very fast.
     */
    @Test
    public void testGenerateLabels_invalidLatLong_returnsEmpty() {
        List<MediaLocationInfo> infos = Collections.singletonList(
                new MediaLocationInfo(TEST_URI_ID, TEST_GEN_MODIFIED, /* invalid latitude */ 200.0,
                        TEST_LONG));

        Map<Long, LocationLabelInfo> resultMap = mLocationResolver.generateLocationLabels(infos);

        assertNotNull(resultMap);
        assertTrue("Map should be empty for invalid coordinates", resultMap.isEmpty());
    }

    /**
     * Tests that an empty list results in a callback with an empty map.
     */
    @Test
    public void testGenerateLabels_emptyList_returnsEmpty() {
        List<MediaLocationInfo> infos = new ArrayList<>();

        Map<Long, LocationLabelInfo> resultMap = mLocationResolver.generateLocationLabels(infos);

        assertNotNull(resultMap);
        assertTrue("Map should be empty for an empty input list", resultMap.isEmpty());
    }
}
