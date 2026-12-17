package com.royenterprise.aibusiness.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.graphics.vector.ImageVector

sealed class Route(val route: String, val label: String, val icon: ImageVector) {
    data object Dashboard : Route("dashboard", "Dashboard", Icons.Filled.Dashboard)
    data object Crm : Route("crm", "CRM & Dues", Icons.Filled.People)
    data object Studio : Route("studio", "Products & Studio", Icons.Filled.Inventory2)
    data object Social : Route("social", "Social & Auto", Icons.Filled.Analytics)
    data object Settings : Route("settings", "Settings", Icons.Filled.Settings)

    companion object {
        val bottomItems = listOf(Dashboard, Crm, Studio, Social, Settings)
    }
}
