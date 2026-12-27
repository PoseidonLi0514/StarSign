package io.starsign.app.navigation

import androidx.compose.runtime.remember
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.compose.navigation
import io.starsign.app.screen.DormDestination
import io.starsign.app.screen.DormGraphDestination
import io.starsign.app.screen.DormScreen

/**
 * 注册寝室账号池同步子图：将 DormViewModel 绑定到 DormGraphDestination，
 * 避免重按底部“寝室”Tab 触发 popUpTo 时销毁状态，并透传系统深链/SuperLink 待处理邀请链接。
 */
fun NavGraphBuilder.dormGraph(
    navController: NavHostController,
    pendingDormInviteUrl: String? = null,
    onDormInviteConsumed: () -> Unit = {}
) {
    navigation<DormGraphDestination>(startDestination = DormDestination) {
        composable<DormDestination> { backStackEntry ->
            val graphEntry = remember(backStackEntry) {
                runCatching { navController.getBackStackEntry(DormGraphDestination) }.getOrNull()
                    ?: backStackEntry
            }
            DormScreen(
                viewModelStoreOwner = graphEntry,
                pendingInviteUrl = pendingDormInviteUrl,
                onPendingInviteConsumed = onDormInviteConsumed
            )
        }
    }
}
