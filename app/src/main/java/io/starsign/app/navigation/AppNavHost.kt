/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.navigation

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import io.starsign.app.screen.CourseListDestination
import io.starsign.app.screen.LoginDestination
import io.starsign.app.screen.LoginPage
import io.starsign.app.screen.WelcomeDestination
import io.starsign.app.screen.WelcomeScreen

/**
 * 应用根导航宿主，统一装配四个业务子图以及欢迎页、登录页。
 */
@Composable
fun AppNavHost(
    navController: NavHostController,
    startDestination: Any,
    isExternalQueryTipsPending: Boolean,
    onExternalQueryTipsConsumed: () -> Unit,
    pendingDormInviteUrl: String? = null,
    onDormInviteConsumed: () -> Unit = {}
) {
    NavHost(
        navController = navController,
        startDestination = startDestination,
        enterTransition = {
            slideInHorizontally(initialOffsetX = { it })
        },
        exitTransition = {
            slideOutHorizontally(targetOffsetX = { -it / 2 }) +
                scaleOut(targetScale = 0.7f) +
                fadeOut()
        },
        popEnterTransition = {
            slideInHorizontally(initialOffsetX = { -it / 2 }) +
                scaleIn(initialScale = 0.7f) +
                fadeIn()
        },
        popExitTransition = {
            slideOutHorizontally(targetOffsetX = { it })
        },
        predictivePopEnterTransition = {
            slideInHorizontally(initialOffsetX = { -it / 2 }) +
                scaleIn(initialScale = 0.7f) +
                fadeIn()
        },
        predictivePopExitTransition = {
            slideOutHorizontally(targetOffsetX = { it })
        }
    ) {
        signGraph(navController)
        otherUserGraph(navController)
        dormGraph(
            navController = navController,
            pendingDormInviteUrl = pendingDormInviteUrl,
            onDormInviteConsumed = onDormInviteConsumed
        )
        settingGraph(
            navController = navController,
            isExternalQueryTipsPending = isExternalQueryTipsPending,
            onExternalQueryTipsConsumed = onExternalQueryTipsConsumed
        )

        composable<WelcomeDestination> {
            WelcomeScreen {
                navController.navigate(LoginDestination()) {
                    popUpTo<WelcomeDestination> {
                        inclusive = true
                    }
                }
            }
        }

        composable<LoginDestination> { entry ->
            LoginPage(entry.toRoute()) {
                navController.navigate(CourseListDestination()) {
                    popUpTo<LoginDestination> {
                        inclusive = true
                    }
                }
            }
        }
    }
}
