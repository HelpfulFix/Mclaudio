package com.mclaudio.di

import android.content.Context
import com.mclaudio.audio.AudioManager
import com.mclaudio.data.AppPreferences
import com.mclaudio.mcp.McpManager
import com.mclaudio.realtime.RealtimeClient
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient {
        return OkHttpClient.Builder()
            .readTimeout(0, TimeUnit.MILLISECONDS) // No timeout for WebSocket
            .build()
    }

    @Provides
    @Singleton
    fun provideAppPreferences(@ApplicationContext context: Context): AppPreferences {
        return AppPreferences(context)
    }

    @Provides
    @Singleton
    fun provideRealtimeClient(okHttpClient: OkHttpClient): RealtimeClient {
        return RealtimeClient(okHttpClient)
    }

    @Provides
    @Singleton
    fun provideAudioManager(): AudioManager {
        return AudioManager()
    }

    @Provides
    @Singleton
    fun provideMcpManager(): McpManager {
        return McpManager()
    }
}
