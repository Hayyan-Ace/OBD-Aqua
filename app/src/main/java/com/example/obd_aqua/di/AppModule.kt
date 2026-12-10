package com.example.obd_aqua.di

import android.content.Context
import com.example.obd_aqua.health.reference.ReferenceRanges
import com.example.obd_aqua.obd.catalog.SignalCatalog
import com.example.obd_aqua.obd.dtc.DtcDescriptions
import com.example.obd_aqua.obd.xray.XrayMap
import com.example.obd_aqua.transport.log.SessionLogStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File
import javax.inject.Qualifier
import javax.inject.Singleton

/** Lives as long as the process: work here survives leaving a screen. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun signalCatalog(): SignalCatalog = SignalCatalog.fromResources()

    @Provides
    @Singleton
    fun dtcDescriptions(): DtcDescriptions = DtcDescriptions.fromResources()

    @Provides
    @Singleton
    fun referenceRanges(): ReferenceRanges = ReferenceRanges.fromResources()

    /** The x-ray model's parts list and trouble-code map, shipped as assets next to the model. */
    @Provides
    @Singleton
    fun xrayMap(@ApplicationContext context: Context): XrayMap {
        fun read(name: String) = context.assets.open(name).bufferedReader().use { it.readText() }
        return XrayMap.fromJson(read(XrayMap.MANIFEST_ASSET), read(XrayMap.MAP_ASSET))
    }

    @Provides
    @Singleton
    @ApplicationScope
    fun applicationScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides
    @Singleton
    fun sessionLogStore(@ApplicationContext context: Context): SessionLogStore =
        SessionLogStore(File(context.filesDir, "logs"))
}
