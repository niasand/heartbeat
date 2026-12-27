package com.heartratemonitor.di

import com.heartratemonitor.data.pref.PreferencesManager
import com.heartratemonitor.data.sync.SyncRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface SyncEntryPoint {
    fun syncRepository(): SyncRepository
    fun preferencesManager(): PreferencesManager
}
