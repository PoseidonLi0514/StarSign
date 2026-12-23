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
import androidx.navigation.toRoute
import org.aquamarine5.brainspark.chaoxingsignfaker.api.ChaoxingHttpClient
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingCourseEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingEasemobIMGroup
import org.aquamarine5.brainspark.chaoxingsignfaker.entity.ChaoxingSignActivityEntity
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.CourseDetailDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.CourseDetailScreen
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.CourseListDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.CourseListScreen
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.GestureSignDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.GestureSignScreen
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.GetLocationDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.GroupDetailDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.GroupDetailScreen
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.GroupListDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.GroupListScreen
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.LocationSignScreen
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.LoginDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.OtherUserGraphDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.PasswordSignDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.PasswordSignScreen
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.PhotoSignDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.PhotoSignScreen
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.QRCodeSignDestination
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.QRCodeSignScreen
import org.aquamarine5.brainspark.chaoxingsignfaker.screen.SignGraphDestination
import kotlin.reflect.typeOf

/**
 * 注册签到主导航图（课程列表、课程/群聊详情及五类签到页面）。
 */
fun NavGraphBuilder.signGraph(navController: NavHostController) {
    navigation<SignGraphDestination>(startDestination = CourseListDestination()) {
        composable<CourseListDestination> { entry ->
            CourseListScreen(
                entry.toRoute(),
                navToDetailDestination = {
                    navController.navigate(it)
                },
                navToSignActivityDestination = {
                    navController.navigate(it)
                },
                navToLoginDestination = {
                    navController.navigate(
                        LoginDestination(
                            failureNetworkRedirectPhoneNumber = ChaoxingHttpClient.instance?.phoneNumber
                        )
                    ) {
                        popUpTo<CourseListDestination> {
                            inclusive = true
                            saveState = true
                        }
                        restoreState = true
                    }
                },
                navToGroupDestination = {
                    navController.navigate(GroupListDestination(it))
                }
            )
        }

        composable<GroupDetailDestination>(
            typeMap = mapOf(
                typeOf<List<ChaoxingEasemobIMGroup>>() to ChaoxingEasemobIMGroup.ChaoxingEasemobIMGroupListNavType
            )
        ) { entry ->
            GroupDetailScreen(
                entry.toRoute(),
                navToGroupListDestination = {
                    navController.navigateUp()
                },
                onSignAction = {
                    navController.navigate(it)
                }
            )
        }

        composable<GroupListDestination> { entry ->
            GroupListScreen(
                entry.toRoute(),
                navToGroupDetail = { destination ->
                    navController.navigate(destination)
                },
                navBack = {
                    navController.navigateUp()
                }
            )
        }

        composable<QRCodeSignDestination> { entry ->
            QRCodeSignScreen(
                entry.toRoute(),
                navToOtherSign = {
                    navController.navigate(it)
                },
                navToOtherUser = {
                    navController.navigate(OtherUserGraphDestination)
                }
            ) {
                navController.navigateUp()
            }
        }

        composable<GetLocationDestination>(
            typeMap = mapOf(
                typeOf<ChaoxingSignActivityEntity>() to ChaoxingSignActivityEntity.SignActivityNavType
            )
        ) { entry ->
            LocationSignScreen(
                entry.toRoute(),
                navToOtherSign = {
                    navController.navigate(it)
                },
                navToCourseDetailDestination = {
                    navController.navigateUp()
                }
            ) {
                navController.navigate(OtherUserGraphDestination)
            }
        }

        composable<CourseDetailDestination>(
            typeMap = mapOf(
                typeOf<List<ChaoxingCourseEntity>>() to ChaoxingCourseEntity.Companion.ChaoxingCourseEntityListNavType
            )
        ) { entry ->
            CourseDetailScreen(
                entry.toRoute(),
                navToSignerDestination = { destination ->
                    navController.navigate(destination)
                },
                navToNonCloningListDestination = {
                    navController.navigate(CourseListDestination(false)) {
                        popUpTo<CourseListDestination>()
                    }
                },
                navToGroupDetailDestination = {
                    navController.navigate(it)
                }
            ) {
                navController.navigateUp()
            }
        }

        composable<PhotoSignDestination> { entry ->
            PhotoSignScreen(
                entry.toRoute(),
                navToOtherSign = {
                    navController.navigate(it)
                },
                navBack = {
                    navController.navigateUp()
                }
            ) {
                navController.navigate(OtherUserGraphDestination)
            }
        }

        composable<GestureSignDestination> { route ->
            GestureSignScreen(
                route.toRoute(),
                navToOtherSign = {
                    navController.navigate(it)
                },
                navToCourseDetailDestination = {
                    navController.navigateUp()
                }
            ) {
                navController.navigate(OtherUserGraphDestination)
            }
        }

        composable<PasswordSignDestination> { route ->
            PasswordSignScreen(
                route.toRoute(),
                navToOtherSign = {
                    navController.navigate(it)
                },
                navToCourseDetailDestination = {
                    navController.navigateUp()
                }
            ) {
                navController.navigate(OtherUserGraphDestination)
            }
        }
    }
}
