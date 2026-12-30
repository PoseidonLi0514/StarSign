/*
 * Copyright (c) 2025-2026, @aquamarine5 (@海蓝色的咕咕鸽). All Rights Reserved.
 * Author: aquamarine5@163.com (Github: https://github.com/aquamarine5) and Brainspark (previously RenegadeCreation)
 * Repository: https://github.com/aquamarine5/ChaoxingSignFaker
 */

package io.starsign.app.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material.BottomNavigation
import androidx.compose.material.BottomNavigationItem
import androidx.compose.material.ContentAlpha
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import io.starsign.app.R
import io.starsign.app.entity.NavigationBarItemData
import io.starsign.app.screen.DormGraphDestination
import io.starsign.app.screen.LoginDestination
import io.starsign.app.screen.OtherUserGraphDestination
import io.starsign.app.screen.SettingGraphDestination
import io.starsign.app.screen.SignGraphDestination
import io.starsign.app.screen.WelcomeDestination
import io.starsign.app.ui.theme.LocalHasCustomBackground
import io.starsign.app.utilities.logUnexpectedError

private val TOP_LEVEL_DESTINATIONS = listOf(
    NavigationBarItemData(
        SignGraphDestination,
        "签到",
        R.drawable.ic_clipboard_pen_line
    ),
    NavigationBarItemData(
        OtherUserGraphDestination,
        "代签",
        R.drawable.ic_users_round
    ),
    NavigationBarItemData(
        DormGraphDestination,
        "寝室",
        R.drawable.ic_dorm_house
    ),
    NavigationBarItemData(
        SettingGraphDestination,
        "设置",
        R.drawable.ic_settings
    )
)

private val HIDDEN_BOTTOM_BAR_ROUTES = listOf(
    WelcomeDestination::class,
    LoginDestination::class
)

private fun shouldShowBottomBar(currentDestination: NavDestination?): Boolean =
    HIDDEN_BOTTOM_BAR_ROUTES.none { route -> currentDestination?.hasRoute(route) == true }

/**
 * 应用底部导航栏：在欢迎页与登录页自动隐藏，切换 Tab 时保留返回栈与页面状态。
 */
@Composable
fun StarSignBottomBar(
    navController: NavHostController,
    isStartupReady: Boolean
) {
    val hapticFeedback = LocalHapticFeedback.current
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val isBottomBarVisible = remember(currentDestination) {
        shouldShowBottomBar(currentDestination)
    }

    val hasCustomBackground = LocalHasCustomBackground.current
    AnimatedVisibility(
        visible = isBottomBarVisible,
        enter = expandVertically(),
        exit = shrinkVertically()
    ) {
        BottomNavigation(
            modifier = Modifier
                .shadow(14.dp, clip = false)
                .background(
                    if (hasCustomBackground) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.88f)
                    } else {
                        MaterialTheme.colorScheme.primaryContainer
                    }
                )
                .navigationBarsPadding(),
            backgroundColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            elevation = 0.dp
        ) {
            TOP_LEVEL_DESTINATIONS.forEach { item ->
                val isSelected =
                    currentDestination?.hierarchy?.any { it.hasRoute(item.destination::class) } == true
                BottomNavigationItem(
                    selected = isSelected,
                    onClick = {
                        if (!isStartupReady) return@BottomNavigationItem
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                        runCatching {
                            if (isSelected) {
                                navController.navigate(item.destination) {
                                    popUpTo(item.destination) {
                                        inclusive = false
                                    }
                                    launchSingleTop = true
                                }
                            } else {
                                navController.navigate(item.destination) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            }
                        }.onFailure {
                            it.logUnexpectedError()
                            it.printStackTrace()
                        }
                    },
                    icon = {
                        val iconColor by animateColorAsState(
                            if (isSelected) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onPrimaryContainer.copy(
                                    alpha = ContentAlpha.medium
                                )
                            },
                            tween(300)
                        )
                        Column {
                            Spacer(modifier = Modifier.size(1.5.dp))
                            Icon(
                                painterResource(item.iconRes),
                                contentDescription = item.name,
                                modifier = Modifier.size(26.dp),
                                tint = iconColor
                            )
                        }
                    },
                    label = {
                        Column {
                            Spacer(modifier = Modifier.size(1.5.dp))
                            Text(
                                item.name,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    },
                    alwaysShowLabel = false
                )
            }
        }
    }
}
