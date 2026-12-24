/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.compose.navigation
import io.starsign.app.screen.CourseListDestination
import io.starsign.app.screen.OtherUserDestination
import io.starsign.app.screen.OtherUserGraphDestination
import io.starsign.app.screen.OtherUserScreen

/**
 * 注册代签用户管理导航图。
 */
fun NavGraphBuilder.otherUserGraph(navController: NavHostController) {
    navigation<OtherUserGraphDestination>(startDestination = OtherUserDestination) {
        composable<OtherUserDestination> {
            OtherUserScreen(
                naviCloneCourseListScreen = {
                    navController.navigate(OtherUserDestination) {
                        popUpTo(navController.graph.id) {
                            inclusive = true
                        }
                        launchSingleTop = true
                    }
                    navController.navigate(CourseListDestination(true))
                }
            ) {
                navController.navigateUp()
            }
        }
    }
}
