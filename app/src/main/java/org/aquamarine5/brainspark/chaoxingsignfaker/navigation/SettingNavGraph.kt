/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.navigation

import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.compose.navigation
import org.aquamarine5.brainspark.chaoxingsignfaker.components.FavoriteLocationSettingComponent
import org.aquamarine5.brainspark.chaoxingsignfaker.components.FavoriteLocationSettingDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.LoginDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.SettingDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.SettingGraphDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.SettingScreen

/**
 * 注册设置导航图（设置主页与收藏签到位置管理页）。
 */
fun NavGraphBuilder.settingGraph(
    navController: NavHostController,
    isExternalQueryTipsPending: Boolean,
    onExternalQueryTipsConsumed: () -> Unit
) {
    navigation<SettingGraphDestination>(startDestination = SettingDestination) {
        composable<SettingDestination> {
            SettingScreen(
                naviToLoginScreen = {
                    navController.navigate(LoginDestination()) {
                        popUpTo<SettingDestination> {
                            inclusive = true
                        }
                    }
                },
                naviToFavoriteLocationSetting = {
                    navController.navigate(FavoriteLocationSettingDestination)
                },
                isExternalQueryTipsPending = isExternalQueryTipsPending,
                onExternalQueryTipsConsumed = onExternalQueryTipsConsumed
            )
        }
        composable<FavoriteLocationSettingDestination>(
            enterTransition = {
                slideInHorizontally(
                    initialOffsetX = { it },
                    animationSpec = tween(300)
                )
            },
            exitTransition = {
                slideOutHorizontally(
                    animationSpec = tween(300),
                    targetOffsetX = { -it }
                )
            },
            popEnterTransition = {
                slideInHorizontally(
                    initialOffsetX = { -it },
                    animationSpec = tween(300)
                )
            },
            popExitTransition = {
                slideOutHorizontally(
                    animationSpec = tween(400),
                    targetOffsetX = { (it * 1.5).toInt() }
                )
            }
        ) {
            FavoriteLocationSettingComponent(
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
