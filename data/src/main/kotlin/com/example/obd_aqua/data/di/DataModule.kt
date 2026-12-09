package com.example.obd_aqua.data.di

import android.content.Context
import androidx.room.Room
import com.example.obd_aqua.data.db.AquaDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DataModule {

    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): AquaDatabase =
        Room.databaseBuilder(context, AquaDatabase::class.java, AquaDatabase.NAME).build()

    @Provides fun tripDao(db: AquaDatabase) = db.tripDao()
    @Provides fun sampleDao(db: AquaDatabase) = db.sampleDao()
    @Provides fun alertDao(db: AquaDatabase) = db.alertDao()
    @Provides fun baselineDao(db: AquaDatabase) = db.baselineDao()
    @Provides fun tripSummaryDao(db: AquaDatabase) = db.tripSummaryDao()
    @Provides fun dtcEventDao(db: AquaDatabase) = db.dtcEventDao()
}
