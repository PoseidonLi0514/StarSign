package io.starsign.app.data.dorm

import android.content.Context
import io.starsign.app.utilities.chaoxingDataStore

/**
 * 应用级寝室同步单例提供器：
 * 统一托管 `DormRepository`（复用 OkHttpClient 连接池与固定证书）与 `DormAutoSyncCoordinator`。
 */
internal object DormRepositoryProvider {
    @Volatile
    private var sharedRepository: DormRepository? = null

    @Volatile
    private var sharedCoordinator: DormAutoSyncCoordinator? = null

    fun get(context: Context): DormRepository {
        sharedRepository?.let { return it }
        return synchronized(this) {
            sharedRepository?.let { return@synchronized it }
            val appContext = context.applicationContext
            DormRepository(
                context = appContext,
                dataStore = appContext.chaoxingDataStore,
                apiClient = DormApiClient()
            ).also { sharedRepository = it }
        }
    }

    fun getAutoSyncCoordinator(context: Context): DormAutoSyncCoordinator {
        sharedCoordinator?.let { return it }
        return synchronized(this) {
            sharedCoordinator?.let { return@synchronized it }
            val appContext = context.applicationContext
            val repo = get(appContext)
            DormAutoSyncCoordinator(
                dataStore = appContext.chaoxingDataStore,
                repository = repo
            ).also { coordinator ->
                sharedCoordinator = coordinator
                coordinator.ensureStarted()
            }
        }
    }
}
