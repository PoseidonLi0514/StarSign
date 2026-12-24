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
import androidx.navigation.toRoute
import io.starsign.app.api.ChaoxingHttpClient
import io.starsign.app.entity.ChaoxingCourseEntity
import io.starsign.app.entity.ChaoxingEasemobIMGroup
import io.starsign.app.entity.ChaoxingSignActivityEntity
import io.starsign.app.screen.CourseDetailDestination
import io.starsign.app.screen.CourseDetailScreen
import io.starsign.app.screen.CourseListDestination
import io.starsign.app.screen.CourseListScreen
import io.starsign.app.screen.GestureSignDestination
import io.starsign.app.screen.GestureSignScreen
import io.starsign.app.screen.GetLocationDestination
import io.starsign.app.screen.GroupDetailDestination
import io.starsign.app.screen.GroupDetailScreen
import io.starsign.app.screen.GroupListDestination
import io.starsign.app.screen.GroupListScreen
import io.starsign.app.screen.LocationSignScreen
import io.starsign.app.screen.LoginDestination
import io.starsign.app.screen.OtherUserGraphDestination
import io.starsign.app.screen.PasswordSignDestination
import io.starsign.app.screen.PasswordSignScreen
import io.starsign.app.screen.PhotoSignDestination
import io.starsign.app.screen.PhotoSignScreen
import io.starsign.app.screen.QRCodeSignDestination
import io.starsign.app.screen.QRCodeSignScreen
import io.starsign.app.screen.SignGraphDestination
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
                },
                onExitCloneSession = {
                    navController.navigate(CourseListDestination(false)) {
                        popUpTo(navController.graph.id) {
                            inclusive = true
                        }
                    }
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
                typeOf<List<ChaoxingCourseEntity>>() to CourseEntityListNavType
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
