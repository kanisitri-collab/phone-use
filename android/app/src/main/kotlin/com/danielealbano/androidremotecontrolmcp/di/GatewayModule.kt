package com.danielealbano.androidremotecontrolmcp.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import com.danielealbano.androidremotecontrolmcp.services.gateway.GatewayApi
import com.danielealbano.androidremotecontrolmcp.services.gateway.GatewayApiClient
import com.danielealbano.androidremotecontrolmcp.services.gateway.gatewayHttpClient
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class GatewayDataStore

private val Context.gatewayDataStore: DataStore<Preferences> by preferencesDataStore(name = "gateway_connection")

@Module
@InstallIn(SingletonComponent::class)
object GatewayModule {
    @Provides
    @Singleton
    @GatewayDataStore
    fun provideGatewayDataStore(
        @ApplicationContext context: Context,
    ): DataStore<Preferences> = context.gatewayDataStore

    @Provides
    @Singleton
    fun provideGatewayApi(): GatewayApi = GatewayApiClient(gatewayHttpClient())
}
