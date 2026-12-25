package io.starsign.app.data.dorm

import android.content.Context
import io.starsign.app.utilities.chaoxingDataStore

/**
 * 应用级寝室同步仓库单例提供器：
 * 复用同一个 DormApiClient / OkHttpClient 连接池与 DataStore 引用，
 * 避免切换底部 Tab 时反复重建连接池与重复解析 X.509 证书。
 */
internal object DormRepositoryProvider {
    @Volatile
    private var sharedRepository: DormRepository? = null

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
}
