/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package org.aquamarine5.brainspark.chaoxingsignfaker.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.compose.navigation
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.CourseListDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.OtherUserDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.OtherUserGraphDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.OtherUserScreen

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
