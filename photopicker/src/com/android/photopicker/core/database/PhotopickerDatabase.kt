/*
 * Copyright 2024 The Android Open Source Project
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

import android.util.Log
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.android.photopicker.core.banners.BannerDefinition
import com.android.photopicker.core.banners.BannerDefinition.Companion.INVALID_APP_ID
import com.android.photopicker.core.banners.BannerDefinition.Companion.getTargetAppId
import com.android.photopicker.core.banners.BannerDefinition.Companion.getTargetAppName
import com.android.photopicker.core.banners.BannerDefinitions
import com.android.photopicker.core.banners.BannerInteractionState
import com.android.photopicker.core.banners.BannerInteractionStateDao
import com.android.photopicker.core.banners.BannerState
import com.android.photopicker.core.banners.BannerStateDao
import com.android.photopicker.core.configuration.PhotopickerConfiguration
import com.android.photopicker.features.cloudmedia.UserCloudMediaProviderSelection
import com.android.photopicker.features.cloudmedia.UserCloudMediaProviderSelectionDao
import com.android.photopicker.features.locationmetadata.LocationButtonDefaultState
import com.android.photopicker.features.locationmetadata.LocationButtonDefaultStateDao

/**
 * A [Room] database for persisting data.
 *
 * Add new @Entity classes to the [entities] mapping, and increment the schema version. Any new @Dao
 * interfaces need to be added to this abstract class so that the Room library will generate a
 * matching implementation.
 *
 * A schema will be generated in packages/providers/MediaProvider/photopicker/schemas when
 * Photopicker is compiled, and be sure to commit any schema changes to source control for managing
 * migrations between versions.
 */
@Database(
    entities =
        [
            BannerState::class,
            BannerInteractionState::class,
            UserCloudMediaProviderSelection::class,
            LocationButtonDefaultState::class,
        ],
    version = 5,
    autoMigrations = [AutoMigration(from = 4, to = 5)],
)
@TypeConverters(Converters::class)
abstract class PhotopickerDatabase : RoomDatabase() {
    abstract fun bannerStateDao(): BannerStateDao

    abstract fun bannerInteractionStateDao(): BannerInteractionStateDao

    abstract fun userCloudMediaProviderSelectionDao(): UserCloudMediaProviderSelectionDao

    abstract fun locationButtonDefaultStateDao(): LocationButtonDefaultStateDao

    companion object {
        private const val TAG = "PhotopickerDatabase"

        /**
         * Database migration from version 1 to version 2 adds new table banner_interaction_states
         */
        val MIGRATION_1_2 =
            object : Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `banner_interaction_states` (`bannerId` TEXT NOT NULL, `appUid` INTEGER NOT NULL, `packageName` TEXT NOT NULL, `isDismissed` INTEGER NOT NULL, `shownCount` INTEGER NOT NULL, PRIMARY KEY(`bannerId`, `appUid`, `packageName`))"
                    )

                    // Copy data from banner_state to banner_interaction_states
                    // Sets packageName to 'system' where uid is 0
                    // Defaults shownCount to 1
                    db.execSQL(
                        "INSERT INTO `banner_interaction_states` (`bannerId`, `appUid`, `packageName`, `isDismissed`, `shownCount`) " +
                            "SELECT CASE `bannerId`" +
                            "        WHEN '${BannerDefinitions.PRIVACY_EXPLAINER.id}' THEN '${BannerDefinition.PRIVACY_EXPLAINER}'\n" +
                            "        WHEN '${BannerDefinitions.SWITCH_PROFILE.id}' THEN '${BannerDefinition.SWITCH_PROFILE}'\n" +
                            "        WHEN '${BannerDefinitions.CLOUD_CHOOSE_ACCOUNT.id}' THEN '${BannerDefinition.CLOUD_CHOOSE_ACCOUNT}'\n" +
                            "        WHEN '${BannerDefinitions.CLOUD_CHOOSE_PROVIDER.id}' THEN '${BannerDefinition.CLOUD_CHOOSE_PROVIDER}'\n" +
                            "        WHEN '${BannerDefinitions.CLOUD_MEDIA_AVAILABLE.id}' THEN '${BannerDefinition.CLOUD_MEDIA_AVAILABLE}'\n" +
                            "    END AS `bannerId` , `uid`, 'system', `dismissed`, 1 " +
                            "FROM `banner_state` " +
                            "WHERE `uid` = 0 "
                    )
                }
            }

        val MIGRATION_2_3 =
            object : Migration(2, 3) {
                override fun migrate(db: SupportSQLiteDatabase) {

                    Log.i(TAG, "Running MIGRATION_2_3 to update bannerIds")

                    val idMap =
                        mapOf(
                            BannerDefinitions.PRIVACY_EXPLAINER.id to
                                BannerDefinition.PRIVACY_EXPLAINER.name,
                            BannerDefinitions.SWITCH_PROFILE.id to
                                BannerDefinition.SWITCH_PROFILE.name,
                            BannerDefinitions.CLOUD_CHOOSE_ACCOUNT.id to
                                BannerDefinition.CLOUD_CHOOSE_ACCOUNT.name,
                            BannerDefinitions.CLOUD_CHOOSE_PROVIDER.id to
                                BannerDefinition.CLOUD_CHOOSE_PROVIDER.name,
                            BannerDefinitions.CLOUD_MEDIA_AVAILABLE.id to
                                BannerDefinition.CLOUD_MEDIA_AVAILABLE.name,
                        )

                    idMap.forEach { (oldId, newId) ->
                        // Attempt to update rows with the oldId to the newId.
                        // This will only update if a conflicting row (newId, appUid, packageName)
                        // does not already exist.
                        val updateSql =
                            """
                            UPDATE banner_interaction_states
                            SET bannerId = '$newId'
                            WHERE bannerId = '$oldId'
                              AND NOT EXISTS (
                                SELECT 1
                                FROM banner_interaction_states AS bis
                                WHERE bis.bannerId = '$newId'
                                  AND bis.appUid = banner_interaction_states.appUid
                                  AND bis.packageName = banner_interaction_states.packageName
                              )
                        """
                        Log.d(TAG, "Migration 2-3: Attempting update for $oldId to $newId")
                        db.execSQL(updateSql)
                    }
                    // Get all valid banner IDs from the BannerDefinition enum.
                    val validBannerIds = BannerDefinition.values().map { it }

                    // Construct the WHERE clause to find bannerIds NOT IN the valid set.
                    // SQLite's IN operator requires a comma-separated list of quoted strings.
                    if (validBannerIds.isNotEmpty()) {
                        val validIdsString =
                            validBannerIds.joinToString(
                                separator = "','",
                                prefix = "'",
                                postfix = "'",
                            )
                        // Delete rows with bannerId values that are not in the current
                        // BannerDefinition enum.
                        val deleteSql =
                            "DELETE FROM `banner_interaction_states` WHERE `bannerId` NOT IN ($validIdsString)"
                        Log.i(TAG, "Migration 2 to 3 deleteSql " + deleteSql)
                        db.execSQL(deleteSql)
                    } else {
                        Log.e(TAG, "Migration 2 to 3 validBannerIds is empty")
                    }

                    Log.i(TAG, "Finished MIGRATION_2_3")
                }
            }

        /**
         * Database migration from version 2 to version 1. Copies data back to banner_state and
         * drops banner_interaction_states.
         */
        val MIGRATION_2_1 =
            object : Migration(2, 1) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    // Copy data from banner_interaction_states to banner_state
                    // We use INSERT OR REPLACE to update existing records or insert new ones
                    db.execSQL(
                        "INSERT OR REPLACE INTO `banner_state` (`bannerId`, `dismissed`, `uid`) " +
                            "SELECT CASE `bannerId`" +
                            "        WHEN '${BannerDefinition.PRIVACY_EXPLAINER}' THEN '${BannerDefinitions.PRIVACY_EXPLAINER.id}'\n" +
                            "        WHEN '${BannerDefinition.PRIVACY_EXPLAINER_LIMITED_ACCESS}' THEN '${BannerDefinitions.PRIVACY_EXPLAINER.id}'\n" +
                            "        WHEN '${BannerDefinition.SWITCH_PROFILE}' THEN '${BannerDefinitions.SWITCH_PROFILE.id}'\n" +
                            "        WHEN '${BannerDefinition.CLOUD_CHOOSE_ACCOUNT}' THEN '${BannerDefinitions.CLOUD_CHOOSE_ACCOUNT.id}'\n" +
                            "        WHEN '${BannerDefinition.CLOUD_CHOOSE_PROVIDER}' THEN '${BannerDefinitions.CLOUD_CHOOSE_PROVIDER.id}'\n" +
                            "        WHEN '${BannerDefinition.CLOUD_MEDIA_AVAILABLE}' THEN '${BannerDefinitions.CLOUD_MEDIA_AVAILABLE.id}'\n" +
                            "    END AS `bannerId`, `isDismissed`, `appUid` " +
                            "FROM `banner_interaction_states`"
                    )

                    // Drop the new table to revert schema to version 1
                    db.execSQL("DROP TABLE IF EXISTS `banner_interaction_states`")
                }
            }

        /** Database migration from version 3 to version 3 */
        val MIGRATION_3_2 =
            object : Migration(3, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    // This migration is intentionally left empty.
                    // We are acknowledging the version downgrade from 3 to 2
                    // but not making any data or schema changes, as the existing
                    // data in banner_interaction_states with v3 bannerIds are valid.
                    Log.i(TAG, "Executing empty MIGRATION_3_2. No data changes.")
                }
            }

        /**
         * Database migration from version 3 to version 4 adds new table
         * 'user_cloud_media_provider_selection'.
         */
        val MIGRATION_3_4 =
            object : Migration(3, 4) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS " +
                            "`user_cloud_media_provider_selection` " +
                            "(`userId` INTEGER NOT NULL, `authority` TEXT, " +
                            "PRIMARY KEY(`userId`))"
                    )
                }
            }

        /**
         * Database migration from version 4 to version 3 drops the table
         * 'user_cloud_media_provider_selection'.
         */
        val MIGRATION_4_3 =
            object : Migration(4, 3) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("DROP TABLE IF EXISTS `user_cloud_media_provider_selection`")
                }
            }

        /**
         * Safely downgrades the database from v5 to v4 by dropping only the newly added location
         * table.
         */
        val MIGRATION_5_4 =
            object : Migration(5, 4) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    // Drop the newly added table
                    db.execSQL("DROP TABLE IF EXISTS ${LocationButtonDefaultState.TABLE_NAME}")
                    Log.i(TAG, "Migrated from database schema v5 to v4.")
                }
            }
    }

    /**
     * Updates the cached CMP authority and resets the dismissed state of the specified banners in a
     * single transaction.
     *
     * @param userId The ID of the user profile making the change.
     * @param newAuthority The new CMP authority to cache (can be null).
     * @param configuration [PhotopickerConfiguration] object for the current picker session
     * @param bannersToReset The list of banners whose dismiss state should be reset.
     * @throws IllegalStateException if calling app info associated with banners to be reset is
     *   invalid
     */
    @Transaction
    open suspend fun resetBannersAndUpdateCloudAuthority(
        userId: Int,
        newAuthority: String?,
        configuration: PhotopickerConfiguration,
        bannersToReset: List<BannerDefinition>,
    ) {
        userCloudMediaProviderSelectionDao()
            .setUserCloudMediaProviderSelection(
                UserCloudMediaProviderSelection(userId = userId, authority = newAuthority)
            )

        // Reset the dismissable state of the provided banners
        bannersToReset.forEach { bannerDef ->
            val targetAppId = getTargetAppId(bannerDef, configuration.callingPackageUid)
            val targetAppName = getTargetAppName(bannerDef, configuration.callingPackage)
            if (targetAppName == null || targetAppId == INVALID_APP_ID) {
                // If there is no calling app info set in configuration then
                // dismissible state for the banner can't actually be updated.
                Log.e(TAG, "Cannot mark " + bannerDef + " as dismissed. Invalid appInfo received.")
                throw IllegalStateException(
                    "Cannot reset banner " + bannerDef + " due to invalid app info."
                )
            }
            bannerInteractionStateDao()
                .setBannerInteractionState(
                    BannerInteractionState(
                        bannerId = bannerDef,
                        appUid = targetAppId,
                        packageName = targetAppName,
                        isDismissed = false,
                        shownCount = 0,
                    )
                )
        }
    }
}

// In Converters.kt
class Converters {
    @TypeConverter
    fun fromBannerId(value: BannerDefinition?): String? {
        return value?.name
    }

    @TypeConverter
    fun toBannerId(value: String?): BannerDefinition? {
        return value?.let { enumValueOf<BannerDefinition>(it) }
    }
}
