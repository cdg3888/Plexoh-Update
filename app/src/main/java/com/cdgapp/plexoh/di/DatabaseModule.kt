package com.cdgapp.plexoh.di

import android.content.Context
import androidx.room.Room
import com.cdgapp.plexoh.data.local.BrowserTabDao
import com.cdgapp.plexoh.data.local.BulkBatchDao
import com.cdgapp.plexoh.data.local.CapturedLinkDao
import com.cdgapp.plexoh.data.local.DownloadDao
import com.cdgapp.plexoh.data.local.FavoriteSiteDao
import com.cdgapp.plexoh.data.local.PlexohDatabase
import com.cdgapp.plexoh.data.local.ShieldAllowlistDao
import com.cdgapp.plexoh.data.local.WatchLaterDao
import com.cdgapp.plexoh.data.local.YouTubeHistoryDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun providePlexohDatabase(@ApplicationContext context: Context): PlexohDatabase =
        Room.databaseBuilder(
            context,
            PlexohDatabase::class.java,
            "plexoh.db"
        )
            .addMigrations(
                PlexohDatabase.MIGRATION_1_2,
                PlexohDatabase.MIGRATION_2_3,
                PlexohDatabase.MIGRATION_3_4,
                PlexohDatabase.MIGRATION_4_5,
                PlexohDatabase.MIGRATION_5_6,
                PlexohDatabase.MIGRATION_6_7,
                PlexohDatabase.MIGRATION_7_8
            )
            .build()

    @Provides
    fun provideDownloadDao(db: PlexohDatabase): DownloadDao = db.downloadDao()

    @Provides
    fun provideBulkBatchDao(db: PlexohDatabase): BulkBatchDao = db.bulkBatchDao()

    @Provides
    fun provideFavoriteSiteDao(db: PlexohDatabase): FavoriteSiteDao = db.favoriteSiteDao()

    @Provides
    fun provideWatchLaterDao(db: PlexohDatabase): WatchLaterDao = db.watchLaterDao()

    @Provides
    fun provideCapturedLinkDao(db: PlexohDatabase): CapturedLinkDao = db.capturedLinkDao()

    @Provides
    fun provideBrowserTabDao(db: PlexohDatabase): BrowserTabDao = db.browserTabDao()

    @Provides
    fun provideShieldAllowlistDao(db: PlexohDatabase): ShieldAllowlistDao = db.shieldAllowlistDao()

    @Provides
    fun provideYouTubeHistoryDao(db: PlexohDatabase): YouTubeHistoryDao = db.youtubeHistoryDao()
}
