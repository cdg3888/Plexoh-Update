package com.cdgapp.plexoh.di

import com.cdgapp.plexoh.data.engines.CompositeMediaExtractorEngine
import com.cdgapp.plexoh.data.engines.ytdlp.YoutubeDLMediaEngine
import com.cdgapp.plexoh.data.repository.RoomLibraryRepository
import com.cdgapp.plexoh.data.shield.RealShieldFilterProvider
import com.cdgapp.plexoh.data.sniffer.RealStreamSnifferEngine
import com.cdgapp.plexoh.data.cast.GoogleDlnaScreencastProvider
import com.cdgapp.plexoh.data.shield.AdGuardDohResolver
import com.cdgapp.plexoh.domain.contracts.LibraryRepository
import com.cdgapp.plexoh.domain.contracts.MediaExtractorEngine
import com.cdgapp.plexoh.domain.contracts.MediaProcessorEngine
import com.cdgapp.plexoh.domain.contracts.ScreencastProvider
import com.cdgapp.plexoh.domain.contracts.ShieldFilterProvider
import com.cdgapp.plexoh.domain.contracts.StreamSnifferEngine
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import javax.inject.Singleton
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient

@Module
@InstallIn(SingletonComponent::class)
abstract class EngineModule {

    @Binds
    @Singleton
    abstract fun bindMediaExtractorEngine(impl: CompositeMediaExtractorEngine): MediaExtractorEngine

    @Binds
    @Singleton
    abstract fun bindMediaProcessorEngine(impl: YoutubeDLMediaEngine): MediaProcessorEngine

    @Binds
    @Singleton
    abstract fun bindShieldFilterProvider(impl: RealShieldFilterProvider): ShieldFilterProvider

    @Binds
    @Singleton
    abstract fun bindStreamSnifferEngine(impl: RealStreamSnifferEngine): StreamSnifferEngine

    @Binds
    @Singleton
    abstract fun bindScreencastProvider(impl: GoogleDlnaScreencastProvider): ScreencastProvider

    @Binds
    @Singleton
    abstract fun bindLibraryRepository(impl: RoomLibraryRepository): LibraryRepository

    companion object {
        @Provides
        @Singleton
        fun provideSharedOkHttpClient(dohResolver: AdGuardDohResolver): OkHttpClient = OkHttpClient.Builder()
            .dns(dohResolver)
            .connectionPool(ConnectionPool(12, 5, TimeUnit.MINUTES))
            .dispatcher(
                Dispatcher().apply {
                    maxRequests = 64
                    maxRequestsPerHost = 12
                }
            )
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
}
