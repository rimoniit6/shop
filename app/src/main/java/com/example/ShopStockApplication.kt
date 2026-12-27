package com.example

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.example.data.DebugSeedData
import com.example.data.ShopDatabase
import com.example.data.ShopRepository
import com.example.services.ExportService
import com.example.sync.LocalStagingDriveClient
import com.example.sync.SyncEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class AppContainer(context: Context) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database: ShopDatabase = ShopDatabase.create(context)
    val exportService: ExportService = ExportService(context)

    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    fun isNetworkConnected(): Boolean {
        val network = connectivityManager.activeNetwork ?: return false
        val caps = connectivityManager.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    val driveClient = LocalStagingDriveClient(File(context.filesDir, "drive_appdata_staging"))

    val syncEngine: SyncEngine = SyncEngine(
        database = database,
        driveClient = driveClient,
        isOnlineProvider = { isNetworkConnected() },
        scope = appScope
    )

    val repository: ShopRepository = ShopRepository(
        database = database,
        onLocalChange = { syncEngine.scheduleDebouncedSync(2_000L) }
    )

    init {
        appScope.launch {
            if (BuildConfig.DEBUG) {
                DebugSeedData.seedIfEmpty(database)
            }
            repository.generateDueRecurringExpenses()
            syncEngine.refreshStatusMeta()
        }
        registerNetworkCallback()
    }

    private fun registerNetworkCallback() {
        runCatching {
            connectivityManager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    syncEngine.onNetworkReturned()
                }
            })
        }
    }
}

class ShopStockApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
