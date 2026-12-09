package com.example.obd_aqua.di

import com.example.obd_aqua.obd.catalog.SignalCatalog
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun signalCatalog(): SignalCatalog = SignalCatalog.fromResources()
}
