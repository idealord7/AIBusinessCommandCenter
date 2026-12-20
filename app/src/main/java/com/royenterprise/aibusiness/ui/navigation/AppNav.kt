package com.royenterprise.aibusiness.ui.navigation

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.royenterprise.aibusiness.ui.aichat.AiChatScreen
import com.royenterprise.aibusiness.ui.browser.BrowserScreen
import com.royenterprise.aibusiness.ui.screens.settings.SettingsScreen

@Composable
fun AppNav() {
    val navController = rememberNavController()
    NavHost(
        navController = navController,
        startDestination = "browser"
    ) {
        composable("browser") {
            BrowserScreen(
                onOpenSettings = { navController.navigate("settings") },
                onOpenAiChat = { url, title, pageContext ->
                    navController.navigate(
                        "ai_chat?url=${Uri.encode(url)}&title=${Uri.encode(title)}&context=${Uri.encode(pageContext.take(1000))}"
                    )
                }
            )
        }
        composable("settings") {
            SettingsScreen(onBack = { navController.popBackStack() })
        }
        composable(
            route = "ai_chat?url={url}&title={title}&context={context}",
            arguments = listOf(
                navArgument("url") { type = NavType.StringType; defaultValue = "" },
                navArgument("title") { type = NavType.StringType; defaultValue = "" },
                navArgument("context") { type = NavType.StringType; defaultValue = "" }
            )
        ) { backStackEntry ->
            val url = backStackEntry.arguments?.getString("url").orEmpty()
            val title = backStackEntry.arguments?.getString("title").orEmpty()
            val pageContext = backStackEntry.arguments?.getString("context").orEmpty()
            AiChatScreen(
                browserUrl = url,
                browserTitle = title,
                browserPageContext = pageContext,
                onBack = { navController.popBackStack() }
            )
        }
    }
}
