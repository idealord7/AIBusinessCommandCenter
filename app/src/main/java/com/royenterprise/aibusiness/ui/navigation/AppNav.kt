package com.royenterprise.aibusiness.ui.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.royenterprise.aibusiness.ui.screens.crm.CrmScreen
import com.royenterprise.aibusiness.ui.screens.dashboard.DashboardScreen
import com.royenterprise.aibusiness.ui.screens.settings.SettingsScreen
import com.royenterprise.aibusiness.ui.screens.social.SocialScreen
import com.royenterprise.aibusiness.ui.screens.studio.StudioScreen

@Composable
fun AppNav() {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination

    Scaffold(
        bottomBar = {
            NavigationBar {
                Route.bottomItems.forEach { item ->
                    val selected = currentDestination?.hierarchy?.any { it.route == item.route } == true
                    NavigationBarItem(
                        selected = selected,
                        onClick = {
                            navController.navigate(item.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(item.icon, contentDescription = item.label) },
                        label = { Text(item.label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, fontSize = 11.sp) }
                    )
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Route.Dashboard.route,
            modifier = Modifier.padding(innerPadding)
        ) {
            composable(Route.Dashboard.route) { DashboardScreen(onNavigate = { navController.navigate(it) }) }
            composable(Route.Crm.route) { CrmScreen() }
            composable(Route.Studio.route) { StudioScreen() }
            composable(Route.Social.route) { SocialScreen() }
            composable(Route.Settings.route) { SettingsScreen() }
        }
    }
}
