package io.starsign.app.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.compose.navigation
import io.starsign.app.screen.DormDestination
import io.starsign.app.screen.DormGraphDestination
import io.starsign.app.screen.DormScreen

/**
 * 注册寝室账号池同步子图。
 */
fun NavGraphBuilder.dormGraph(navController: NavHostController) {
    navigation<DormGraphDestination>(startDestination = DormDestination) {
        composable<DormDestination> {
            DormScreen()
        }
    }
}
