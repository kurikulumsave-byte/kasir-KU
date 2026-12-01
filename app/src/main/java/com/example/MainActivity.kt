package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.data.remote.StartupDestination
import com.example.ui.components.BusyOverlayDialog
import com.example.ui.screens.KasirMainScreen
import com.example.ui.screens.LoginScreen
import com.example.ui.screens.OwnerMainScreen
import com.example.ui.screens.SetupDatabaseScreen
import com.example.ui.screens.SplashScreen
import com.example.ui.theme.KasirKuTheme
import com.example.ui.viewmodel.KasirViewModel

object KasirRoutes {
    const val ROUTE_SPLASH = "splash"
    const val ROUTE_SETUP = "setup_database"
    const val ROUTE_LOGIN = "login"
    const val ROUTE_OWNER_MAIN = "owner_main"
    const val ROUTE_KASIR_MAIN = "kasir_main"
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            KasirKuTheme {
                KasirKuApp()
            }
        }
    }
}

@Composable
fun KasirKuApp(viewModel: KasirViewModel = viewModel()) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val busyMessage by viewModel.busyMessage.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.events.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        NavHost(
            navController = navController,
            startDestination = KasirRoutes.ROUTE_SPLASH,
            enterTransition = { fadeIn() },
            exitTransition = { fadeOut() }
        ) {
            composable(KasirRoutes.ROUTE_SPLASH) {
                SplashScreen(
                    onResolveDestination = { viewModel.resolveStartupDestination() },
                    onNavigateToSetup = {
                        navController.navigate(KasirRoutes.ROUTE_SETUP) {
                            popUpTo(KasirRoutes.ROUTE_SPLASH) { inclusive = true }
                        }
                    },
                    onNavigateToLogin = {
                        navController.navigate(KasirRoutes.ROUTE_LOGIN) {
                            popUpTo(KasirRoutes.ROUTE_SPLASH) { inclusive = true }
                        }
                    },
                    onNavigateToOwnerMain = {
                        navController.navigate(KasirRoutes.ROUTE_OWNER_MAIN) {
                            popUpTo(KasirRoutes.ROUTE_SPLASH) { inclusive = true }
                        }
                    },
                    onNavigateToKasirMain = {
                        navController.navigate(KasirRoutes.ROUTE_KASIR_MAIN) {
                            popUpTo(KasirRoutes.ROUTE_SPLASH) { inclusive = true }
                        }
                    }
                )
            }

            composable(KasirRoutes.ROUTE_SETUP) {
                SetupDatabaseScreen(
                    viewModel = viewModel,
                    onNavigateToLogin = {
                        navController.navigate(KasirRoutes.ROUTE_LOGIN) {
                            popUpTo(KasirRoutes.ROUTE_SETUP) { inclusive = true }
                        }
                    },
                    onDemoDestination = { destination ->
                        val route = when (destination) {
                            StartupDestination.OWNER_MAIN -> KasirRoutes.ROUTE_OWNER_MAIN
                            StartupDestination.KASIR_MAIN -> KasirRoutes.ROUTE_KASIR_MAIN
                            StartupDestination.LOGIN -> KasirRoutes.ROUTE_LOGIN
                            StartupDestination.SETUP -> KasirRoutes.ROUTE_SETUP
                        }
                        navController.navigate(route) {
                            popUpTo(KasirRoutes.ROUTE_SETUP) { inclusive = true }
                        }
                    }
                )
            }

            composable(KasirRoutes.ROUTE_LOGIN) {
                LoginScreen(
                    viewModel = viewModel,
                    onLoginSuccess = { user ->
                        val target = if (user.isOwner) {
                            KasirRoutes.ROUTE_OWNER_MAIN
                        } else {
                            KasirRoutes.ROUTE_KASIR_MAIN
                        }
                        navController.navigate(target) {
                            popUpTo(KasirRoutes.ROUTE_LOGIN) { inclusive = true }
                        }
                    },
                    onChangeDatabase = {
                        navController.navigate(KasirRoutes.ROUTE_SETUP)
                    },
                    onExitDemoToSetup = {
                        navController.navigate(KasirRoutes.ROUTE_SETUP) {
                            popUpTo(KasirRoutes.ROUTE_LOGIN) { inclusive = true }
                        }
                    }
                )
            }

            composable(KasirRoutes.ROUTE_OWNER_MAIN) {
                OwnerMainScreen(
                    viewModel = viewModel,
                    onLogout = {
                        navController.navigate(KasirRoutes.ROUTE_LOGIN) {
                            popUpTo(KasirRoutes.ROUTE_OWNER_MAIN) { inclusive = true }
                        }
                    },
                    onExitDemoToSetup = {
                        navController.navigate(KasirRoutes.ROUTE_SETUP) {
                            popUpTo(KasirRoutes.ROUTE_OWNER_MAIN) { inclusive = true }
                        }
                    }
                )
            }

            composable(KasirRoutes.ROUTE_KASIR_MAIN) {
                KasirMainScreen(
                    viewModel = viewModel,
                    onLogout = {
                        navController.navigate(KasirRoutes.ROUTE_LOGIN) {
                            popUpTo(KasirRoutes.ROUTE_KASIR_MAIN) { inclusive = true }
                        }
                    },
                    onExitDemoToSetup = {
                        navController.navigate(KasirRoutes.ROUTE_SETUP) {
                            popUpTo(KasirRoutes.ROUTE_KASIR_MAIN) { inclusive = true }
                        }
                    }
                )
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 12.dp)
        )

        BusyOverlayDialog(isBusy = isBusy, message = busyMessage)
    }
}
