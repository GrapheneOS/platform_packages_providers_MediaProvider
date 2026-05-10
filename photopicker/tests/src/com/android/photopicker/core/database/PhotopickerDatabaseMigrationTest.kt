/*
 * Copyright 2026 The Android Open Source Project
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

package com.android.photopicker.core.database

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.android.photopicker.core.banners.BannerDefinition
import com.android.photopicker.core.banners.BannerDefinitions
import com.google.common.truth.Truth.assertThat
import java.io.IOException
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhotopickerDatabaseMigrationTest {
    private lateinit var database: SupportSQLiteDatabase
    private val TEST_DB = "migration-test"

    @JvmField
    @get:Rule
    val helper: MigrationTestHelper =
        MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            PhotopickerDatabase::class.java,
            emptyList(),
            FrameworkSQLiteOpenHelperFactory(),
        )

    // Add other upgrade migrations added to the photopicker database to this test
    @Test
    @Throws(IOException::class)
    fun testAllUpgradeMigrations() {
        // Create earliest version of the database.
        helper.createDatabase(TEST_DB, 1).apply { close() }

        // Open latest version of the database. Room validates the schema
        // once all migrations execute.
        Room.databaseBuilder(
                InstrumentationRegistry.getInstrumentation().targetContext,
                PhotopickerDatabase::class.java,
                TEST_DB,
            )
            .addMigrations(
                PhotopickerDatabase.MIGRATION_1_2,
                PhotopickerDatabase.MIGRATION_2_3,
                PhotopickerDatabase.MIGRATION_3_4,
                // Note: We don't need to add 4 to 5 here because it's an AutoMigration
                // Room will automatically pick it up and apply it to get to version 5!
            )
            .build()
            .apply { openHelper.writableDatabase.close() }
    }

    @Test
    @Throws(IOException::class)
    fun migrate1To2() {
        // Create the database in version 1
        database =
            helper.createDatabase(TEST_DB, version = 1).apply {
                // Insert a row that SHOULD be migrated (uid = 0)
                execSQL(
                    "INSERT INTO banner_state (bannerId, uid, dismissed) VALUES ('${BannerDefinitions.PRIVACY_EXPLAINER.id}', 0, 1)"
                )
                // Insert a row that SHOULD NOT be migrated (uid != 0)
                execSQL(
                    "INSERT INTO banner_state (bannerId, uid, dismissed) VALUES ('${BannerDefinitions.SWITCH_PROFILE.id}', 100, 1)"
                )
                close()
            }

        // Run the migration
        database =
            helper.runMigrationsAndValidate(TEST_DB, 2, true, PhotopickerDatabase.MIGRATION_1_2)

        // Verify that the new table 'banner_interaction_states' exists and has the correct columns
        val cursor = database.query("SELECT * FROM banner_interaction_states")
        val columns = cursor.columnNames.toList()

        assertThat(columns.contains("bannerId")).isTrue()
        assertThat(columns.contains("appUid")).isTrue()
        assertThat(columns.contains("packageName")).isTrue()
        assertThat(columns.contains("isDismissed")).isTrue()
        assertThat(columns.contains("shownCount")).isTrue()

        // Verify data migration:
        // 1. Only the row with uid=0 should be copied.
        // 2. packageName should be 'system'.
        // 3. shownCount should be 1.
        assertThat(cursor.count).isEqualTo(1)

        cursor.moveToFirst()
        val bannerIdIndex = cursor.getColumnIndex("bannerId")
        val appIdIndex = cursor.getColumnIndex("appUid")
        val packageNameIndex = cursor.getColumnIndex("packageName")
        val isDismissedIndex = cursor.getColumnIndex("isDismissed")
        val shownCountIndex = cursor.getColumnIndex("shownCount")

        assertThat(cursor.getString(bannerIdIndex))
            .isEqualTo(BannerDefinition.PRIVACY_EXPLAINER.name)
        assertThat(cursor.getInt(appIdIndex)).isEqualTo(0)
        assertThat(cursor.getString(packageNameIndex)).isEqualTo("system")
        assertThat(cursor.getInt(isDismissedIndex)).isEqualTo(1)
        assertThat(cursor.getInt(shownCountIndex)).isEqualTo(1)

        cursor.close()
    }

    @Test
    fun migrateDowngrade2To1() {
        // Create the database in version 2
        var db =
            helper.createDatabase(TEST_DB, 2).apply {
                execSQL(
                    "INSERT INTO `banner_interaction_states` " +
                        "(`bannerId`, `appUid`, `packageName`, `isDismissed`, `shownCount`) " +
                        "VALUES ('${BannerDefinition.CLOUD_CHOOSE_ACCOUNT}', 0, 'system', 1, 5)"
                )

                execSQL(
                    "INSERT INTO `banner_interaction_states` " +
                        "(`bannerId`, `appUid`, `packageName`, `isDismissed`, `shownCount`) " +
                        "VALUES ('${BannerDefinition.PRIVACY_EXPLAINER}', 0, 'system', 0, 1)"
                )

                execSQL(
                    "INSERT INTO `banner_interaction_states` " +
                        "(`bannerId`, `appUid`, `packageName`, `isDismissed`, `shownCount`) " +
                        "VALUES ('${BannerDefinition.SWITCH_PROFILE}', 12345, 'app', 1, 1)"
                )
                close()
            }

        // Run migration to version 1
        db = helper.runMigrationsAndValidate(TEST_DB, 1, true, PhotopickerDatabase.MIGRATION_2_1)

        // Verify data was copied back to the old table (banner_state)
        val cursor = db.query("SELECT * FROM `banner_state`")

        assertThat(cursor.count).isEqualTo(3)

        while (cursor.moveToNext()) {
            val bannerId = cursor.getString(cursor.getColumnIndex("bannerId"))
            val uid = cursor.getInt(cursor.getColumnIndex("uid"))
            val dismissed = cursor.getInt(cursor.getColumnIndex("dismissed"))

            when (bannerId) {
                BannerDefinitions.CLOUD_CHOOSE_ACCOUNT.id -> {
                    assertThat(uid).isEqualTo(0)
                    assertThat(dismissed).isEqualTo(1)
                }
                BannerDefinitions.PRIVACY_EXPLAINER.id -> {
                    assertThat(uid).isEqualTo(0)
                    assertThat(dismissed).isEqualTo(0)
                }

                BannerDefinitions.SWITCH_PROFILE.id -> {
                    assertThat(uid).isEqualTo(12345)
                    assertThat(dismissed).isEqualTo(1)
                }
            }
        }
        cursor.close()

        // Verify the new table was dropped
        val tableCheckCursor =
            db.query(
                "SELECT name FROM sqlite_master WHERE type='table' AND name='banner_interaction_states'"
            )
        assertThat(tableCheckCursor.count).isEqualTo(0)
        tableCheckCursor.close()
    }

    @Test
    fun testMigrate2To3() {
        var database =
            helper.createDatabase(TEST_DB, 2).apply {
                execSQL(
                    "INSERT INTO `banner_interaction_states` " +
                        "(`bannerId`, `appUid`, `packageName`, `isDismissed`, `shownCount`) " +
                        "VALUES ('${BannerDefinitions.CLOUD_CHOOSE_ACCOUNT.id}', 0, 'system', 1, 5)"
                )

                execSQL(
                    "INSERT INTO `banner_interaction_states` " +
                        "(`bannerId`, `appUid`, `packageName`, `isDismissed`, `shownCount`) " +
                        "VALUES ('${BannerDefinitions.PRIVACY_EXPLAINER.id}', 0, 'system', 1, 1)"
                )

                execSQL(
                    "INSERT INTO `banner_interaction_states` " +
                        "(`bannerId`, `appUid`, `packageName`, `isDismissed`, `shownCount`) " +
                        "VALUES ('${BannerDefinition.SWITCH_PROFILE}', 12345, 'app', 1, 1)"
                )
                close()
            }

        // Run the migration
        database =
            helper.runMigrationsAndValidate(TEST_DB, 3, true, PhotopickerDatabase.MIGRATION_2_3)

        // Verify that the new table 'banner_interaction_states' exists and has the correct columns
        val cursor = database.query("SELECT * FROM banner_interaction_states")
        val columns = cursor.columnNames.toList()

        assertThat(columns.contains("bannerId")).isTrue()
        assertThat(columns.contains("appUid")).isTrue()
        assertThat(columns.contains("packageName")).isTrue()
        assertThat(columns.contains("isDismissed")).isTrue()
        assertThat(columns.contains("shownCount")).isTrue()

        assertThat(cursor.count).isEqualTo(3)

        cursor.moveToFirst()
        val bannerIdIndex = cursor.getColumnIndex("bannerId")
        val appIdIndex = cursor.getColumnIndex("appUid")
        val packageNameIndex = cursor.getColumnIndex("packageName")
        val isDismissedIndex = cursor.getColumnIndex("isDismissed")
        val shownCountIndex = cursor.getColumnIndex("shownCount")

        assertThat(cursor.getString(bannerIdIndex))
            .isEqualTo(BannerDefinition.CLOUD_CHOOSE_ACCOUNT.name)
        assertThat(cursor.getInt(appIdIndex)).isEqualTo(0)
        assertThat(cursor.getString(packageNameIndex)).isEqualTo("system")
        assertThat(cursor.getInt(isDismissedIndex)).isEqualTo(1)
        assertThat(cursor.getInt(shownCountIndex)).isEqualTo(5)

        assertThat(cursor.moveToNext()).isTrue()
        assertThat(cursor.getString(bannerIdIndex))
            .isEqualTo(BannerDefinition.PRIVACY_EXPLAINER.name)
        assertThat(cursor.getInt(appIdIndex)).isEqualTo(0)
        assertThat(cursor.getString(packageNameIndex)).isEqualTo("system")
        assertThat(cursor.getInt(isDismissedIndex)).isEqualTo(1)
        assertThat(cursor.getInt(shownCountIndex)).isEqualTo(1)

        assertThat(cursor.moveToNext()).isTrue()
        assertThat(cursor.getString(bannerIdIndex)).isEqualTo(BannerDefinition.SWITCH_PROFILE.name)
        assertThat(cursor.getInt(appIdIndex)).isEqualTo(12345)
        assertThat(cursor.getString(packageNameIndex)).isEqualTo("app")
        assertThat(cursor.getInt(isDismissedIndex)).isEqualTo(1)
        assertThat(cursor.getInt(shownCountIndex)).isEqualTo(1)

        cursor.close()
    }

    @Test
    fun testMigrateDowngrade3To2() {
        var database =
            helper.createDatabase(TEST_DB, 3).apply {
                execSQL(
                    "INSERT INTO `banner_interaction_states` " +
                        "(`bannerId`, `appUid`, `packageName`, `isDismissed`, `shownCount`) " +
                        "VALUES ('${BannerDefinition.CLOUD_CHOOSE_ACCOUNT}', 0, 'system', 1, 5)"
                )

                execSQL(
                    "INSERT INTO `banner_interaction_states` " +
                        "(`bannerId`, `appUid`, `packageName`, `isDismissed`, `shownCount`) " +
                        "VALUES ('${BannerDefinition.PRIVACY_EXPLAINER}', 0, 'system', 1, 1)"
                )

                execSQL(
                    "INSERT INTO `banner_interaction_states` " +
                        "(`bannerId`, `appUid`, `packageName`, `isDismissed`, `shownCount`) " +
                        "VALUES ('${BannerDefinition.SWITCH_PROFILE}', 12345, 'app', 1, 1)"
                )
                close()
            }

        // Run the migration
        database =
            helper.runMigrationsAndValidate(TEST_DB, 2, true, PhotopickerDatabase.MIGRATION_3_2)

        // Verify that table 'banner_interaction_states' exists and has the correct columns
        val cursor = database.query("SELECT * FROM banner_interaction_states")
        val columns = cursor.columnNames.toList()

        assertThat(columns.contains("bannerId")).isTrue()
        assertThat(columns.contains("appUid")).isTrue()
        assertThat(columns.contains("packageName")).isTrue()
        assertThat(columns.contains("isDismissed")).isTrue()
        assertThat(columns.contains("shownCount")).isTrue()

        assertThat(cursor.count).isEqualTo(3)

        cursor.moveToFirst()
        val bannerIdIndex = cursor.getColumnIndex("bannerId")
        val appIdIndex = cursor.getColumnIndex("appUid")
        val packageNameIndex = cursor.getColumnIndex("packageName")
        val isDismissedIndex = cursor.getColumnIndex("isDismissed")
        val shownCountIndex = cursor.getColumnIndex("shownCount")

        assertThat(cursor.getString(bannerIdIndex))
            .isEqualTo(BannerDefinition.CLOUD_CHOOSE_ACCOUNT.name)
        assertThat(cursor.getInt(appIdIndex)).isEqualTo(0)
        assertThat(cursor.getString(packageNameIndex)).isEqualTo("system")
        assertThat(cursor.getInt(isDismissedIndex)).isEqualTo(1)
        assertThat(cursor.getInt(shownCountIndex)).isEqualTo(5)

        assertThat(cursor.moveToNext()).isTrue()
        assertThat(cursor.getString(bannerIdIndex))
            .isEqualTo(BannerDefinition.PRIVACY_EXPLAINER.name)
        assertThat(cursor.getInt(appIdIndex)).isEqualTo(0)
        assertThat(cursor.getString(packageNameIndex)).isEqualTo("system")
        assertThat(cursor.getInt(isDismissedIndex)).isEqualTo(1)
        assertThat(cursor.getInt(shownCountIndex)).isEqualTo(1)

        assertThat(cursor.moveToNext()).isTrue()
        assertThat(cursor.getString(bannerIdIndex)).isEqualTo(BannerDefinition.SWITCH_PROFILE.name)
        assertThat(cursor.getInt(appIdIndex)).isEqualTo(12345)
        assertThat(cursor.getString(packageNameIndex)).isEqualTo("app")
        assertThat(cursor.getInt(isDismissedIndex)).isEqualTo(1)
        assertThat(cursor.getInt(shownCountIndex)).isEqualTo(1)

        cursor.close()
    }

    @Test
    @Throws(IOException::class)
    fun migrate3To4() {
        // Create the database in version 3
        helper.createDatabase(TEST_DB, version = 3).close()

        // Run the migration to version 4
        database =
            helper.runMigrationsAndValidate(TEST_DB, 4, true, PhotopickerDatabase.MIGRATION_3_4)

        // Verify that the new table 'user_cloud_media_provider_selection' exists and has the
        // correct columns
        val cursor = database.query("SELECT * FROM `user_cloud_media_provider_selection`")
        val columns = cursor.columnNames.toList()

        assertThat(columns.contains("userId")).isTrue()
        assertThat(columns.contains("authority")).isTrue()
        assertThat(cursor.count).isEqualTo(0) // Should be empty initially

        cursor.close()
        database.close()
    }

    @Test
    @Throws(IOException::class)
    fun migrateDowngrade4To3() {
        // Create the database in version 4
        var db =
            helper.createDatabase(TEST_DB, 4).apply {
                // Insert some test data into user_cloud_media_provider_selection
                execSQL(
                    "INSERT INTO `user_cloud_media_provider_selection` " +
                        "(userId, authority) VALUES (0, 'com.example.authority')"
                )
                close()
            }

        // Run migration back to version 3
        db = helper.runMigrationsAndValidate(TEST_DB, 3, true, PhotopickerDatabase.MIGRATION_4_3)

        // Verify the user_cloud_media_provider_selection table was dropped
        val tableCheckCursor =
            db.query(
                "SELECT name FROM sqlite_master WHERE type='table' AND " +
                    "name='user_cloud_media_provider_selection'"
            )
        assertThat(tableCheckCursor.count).isEqualTo(0)
        tableCheckCursor.close()
        db.close()
    }

    @Test
    @Throws(IOException::class)
    fun testMigrate4To5() {
        val uid = 10123
        val packageName = "com.example.app"
        val locationButtonStatus = 1

        // Create the database in version 4
        database =
            helper.createDatabase(TEST_DB, 4).apply {
                // Insert some data into the v4 table to ensure it survives the migration
                execSQL(
                    "INSERT INTO `user_cloud_media_provider_selection` " +
                        "(userId, authority) VALUES (0, 'com.example.authority')"
                )
                close()
            }

        // Run the AutoMigration to version 5
        database = helper.runMigrationsAndValidate(TEST_DB, 5, true)

        // Verify the old data from v4 was preserved perfectly
        val cursor = database.query("SELECT * FROM user_cloud_media_provider_selection")
        assertThat(cursor.count).isEqualTo(1)

        cursor.moveToFirst()
        assertThat(cursor.getInt(cursor.getColumnIndexOrThrow("userId"))).isEqualTo(0)
        assertThat(cursor.getString(cursor.getColumnIndexOrThrow("authority")))
            .isEqualTo("com.example.authority")
        cursor.close()

        // Verify the new table was created and can be written to
        // Note: SQLite stores Booleans as integers (1 = true, 0 = false)
        database.execSQL(
            "INSERT INTO location_button_default_state (uid, packageName, locationButtonStatus) " +
                "VALUES ($uid, '$packageName', $locationButtonStatus)"
        )
        val locationCursor = database.query("SELECT * FROM location_button_default_state")
        assertThat(locationCursor.count).isEqualTo(1)

        locationCursor.moveToFirst()
        assertThat(locationCursor.getInt(locationCursor.getColumnIndexOrThrow("uid")))
            .isEqualTo(uid)
        assertThat(locationCursor.getString(locationCursor.getColumnIndexOrThrow("packageName")))
            .isEqualTo(packageName)
        assertThat(
                locationCursor.getInt(locationCursor.getColumnIndexOrThrow("locationButtonStatus"))
            )
            .isEqualTo(locationButtonStatus)
        locationCursor.close()
    }

    @Test
    @Throws(IOException::class)
    fun testMigrateDowngrade5To4() {
        val uid = 10456
        val packageName = "com.example.app2"
        val locationButtonStatus = 0

        // Create the database in version 5
        database =
            helper.createDatabase(TEST_DB, 5).apply {
                // Insert data into both v4 and v5 tables
                execSQL(
                    "INSERT INTO `user_cloud_media_provider_selection` " +
                        "(userId, authority) VALUES (0, 'com.example.authority')"
                )
                execSQL(
                    "INSERT INTO location_button_default_state (uid, packageName, locationButtonStatus) " +
                        "VALUES ($uid, '$packageName', $locationButtonStatus)"
                )
                close()
            }

        // Run the manual downgrade migration to version 4
        database =
            helper.runMigrationsAndValidate(TEST_DB, 4, true, PhotopickerDatabase.MIGRATION_5_4)

        // Verify the old data (from v4) is still preserved
        val cursor = database.query("SELECT * FROM user_cloud_media_provider_selection")
        assertThat(cursor.count).isEqualTo(1)

        cursor.moveToFirst()
        assertThat(cursor.getInt(cursor.getColumnIndexOrThrow("userId"))).isEqualTo(0)
        assertThat(cursor.getString(cursor.getColumnIndexOrThrow("authority")))
            .isEqualTo("com.example.authority")
        cursor.close()

        // Verify the new table (v5) was successfully dropped to prevent crashes
        val tableCheckCursor =
            database.query(
                "SELECT name FROM sqlite_master WHERE type='table' AND name='location_button_default_state'"
            )
        assertThat(tableCheckCursor.count).isEqualTo(0)
        tableCheckCursor.close()
    }
}
