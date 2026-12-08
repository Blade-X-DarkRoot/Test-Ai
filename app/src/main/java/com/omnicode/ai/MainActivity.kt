package com.omnicode.ai

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.compose.*
import com.omnicode.ai.runtime.AiCodingAgentEngine
import com.omnicode.ai.runtime.LinuxRuntimeManager
import com.omnicode.ai.ui.screens.*
import com.omnicode.ai.ui.theme.OmniCodeTheme

sealed class Screen(val route: String, val title: String, val icon: ImageVector) {
    object Home : Screen("home", "Home", Icons.Default.Dashboard)
    object Agent : Screen("agent", "Agent", Icons.Default.SmartToy)
    object Workspace : Screen("workspace", "Files", Icons.Default.Folder)
    object Runtime : Screen("runtime", "Runtime", Icons.Default.Terminal)
    object Providers : Screen("providers", "OmniRoute", Icons.Default.Hub)
    object Build : Screen("build", "Build", Icons.Default.Build)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val runtimeManager = LinuxRuntimeManager(applicationContext)
        val agentEngine = AiCodingAgentEngine(applicationContext, runtimeManager)

        setContent {
            OmniCodeTheme {
                val navController = rememberNavController()
                val items = listOf(
                    Screen.Home, Screen.Agent, Screen.Workspace,
                    Screen.Runtime, Screen.Providers, Screen.Build
                )

                Scaffold(
                    bottomBar = {
                        NavigationBar {
                            val navBackStackEntry by navController.currentBackStackEntryAsState()
                            val currentRoute = navBackStackEntry?.destination?.route
                            items.forEach { screen ->
                                NavigationBarItem(
                                    icon = { Icon(screen.icon, contentDescription = screen.title) },
                                    label = { Text(screen.title, maxLines = 1) },
                                    selected = currentRoute == screen.route,
                                    onClick = {
                                        navController.navigate(screen.route) {
                                            popUpTo(navController.graph.startDestinationId)
                                            launchSingleTop = true
                                        }
                                    }
                                )
                            }
                        }
                    }
                ) { innerPadding ->
                    NavHost(
                        navController = navController,
                        startDestination = Screen.Home.route,
                        modifier = Modifier.padding(innerPadding)
                    ) {
                        composable(Screen.Home.route) { HomeDashboardScreen(runtimeManager, navController) }
                        composable(Screen.Agent.route) { AiAgentScreen(agentEngine) }
                        composable(Screen.Workspace.route) { WorkspaceScreen(runtimeManager) }
                        composable(Screen.Runtime.route) { RuntimeManagerScreen(runtimeManager) }
                        composable(Screen.Providers.route) { AiProvidersScreen(runtimeManager) }
                        composable(Screen.Build.route) { BuildExportScreen(runtimeManager) }
                    }
                }
            }
        }
    }
}
