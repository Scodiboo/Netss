package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.netstress.NetStressApplication
import com.example.netstress.feature.NetStressViewModelFactory
import com.example.netstress.feature.device.DeviceDetailScreen
import com.example.netstress.feature.device.DeviceTestViewModel
import com.example.netstress.feature.history.HistoryScreen
import com.example.netstress.feature.history.HistoryViewModel
import com.example.netstress.feature.history.RunDetailScreen
import com.example.netstress.feature.router.RouterScreen
import com.example.netstress.feature.router.RouterViewModel
import com.example.netstress.feature.scan.ScanScreen
import com.example.netstress.feature.scan.ScanViewModel
import com.example.netstress.feature.selfstress.SelfStressScreen
import com.example.netstress.feature.selfstress.SelfStressViewModel
import com.example.netstress.feature.settings.SettingsScreen
import com.example.netstress.feature.settings.SettingsViewModel
import com.example.ui.theme.NetStressTheme
import kotlinx.serialization.Serializable

@Serializable
data object ScanRoute

@Serializable
data class DeviceDetailRoute(
    val targetIp: String,
    val targetName: String,
    val isRouter: Boolean,
    val macAddress: String? = null,
    val vendor: String? = null
)

@Serializable
data object RouterRoute

@Serializable
data object SelfStressRoute

@Serializable
data object HistoryRoute

@Serializable
data class RunDetailRoute(val runId: Long)

@Serializable
data object SettingsRoute

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val appContainer = (application as NetStressApplication).container
        val vmFactory = NetStressViewModelFactory(appContainer)

        setContent {
            NetStressTheme {
                val navController = rememberNavController()
                val backStackEntry by navController.currentBackStackEntryAsState()
                val currentDest = backStackEntry?.destination

                fun navigateTab(route: Any) {
                    navController.navigate(route) {
                        popUpTo(navController.graph.findStartDestination().id) {
                            saveState = true
                        }
                        launchSingleTop = true
                        restoreState = true
                    }
                }

                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    contentWindowInsets = WindowInsets.safeDrawing,
                    bottomBar = {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            windowInsets = WindowInsets.navigationBars
                        ) {
                            NavigationBarItem(
                                selected = currentDest?.hasRoute<ScanRoute>() == true ||
                                    currentDest?.hasRoute<DeviceDetailRoute>() == true,
                                onClick = { navigateTab(ScanRoute) },
                                icon = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_radar),
                                        contentDescription = null,
                                        modifier = Modifier.size(22.dp)
                                    )
                                },
                                label = { Text(stringResource(R.string.nav_scan)) },
                                modifier = Modifier.testTag("nav_scan")
                            )
                            NavigationBarItem(
                                selected = currentDest?.hasRoute<RouterRoute>() == true,
                                onClick = { navigateTab(RouterRoute) },
                                icon = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_router),
                                        contentDescription = null,
                                        modifier = Modifier.size(22.dp)
                                    )
                                },
                                label = { Text(stringResource(R.string.nav_router)) },
                                modifier = Modifier.testTag("nav_router")
                            )
                            NavigationBarItem(
                                selected = currentDest?.hasRoute<SelfStressRoute>() == true,
                                onClick = { navigateTab(SelfStressRoute) },
                                icon = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_cpu),
                                        contentDescription = null,
                                        modifier = Modifier.size(22.dp)
                                    )
                                },
                                label = { Text(stringResource(R.string.nav_self_stress)) },
                                modifier = Modifier.testTag("nav_self_stress")
                            )
                            NavigationBarItem(
                                selected = currentDest?.hasRoute<HistoryRoute>() == true ||
                                    currentDest?.hasRoute<RunDetailRoute>() == true,
                                onClick = { navigateTab(HistoryRoute) },
                                icon = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_history),
                                        contentDescription = null,
                                        modifier = Modifier.size(22.dp)
                                    )
                                },
                                label = { Text(stringResource(R.string.nav_history)) },
                                modifier = Modifier.testTag("nav_history")
                            )
                            NavigationBarItem(
                                selected = currentDest?.hasRoute<SettingsRoute>() == true,
                                onClick = { navigateTab(SettingsRoute) },
                                icon = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_settings),
                                        contentDescription = null,
                                        modifier = Modifier.size(22.dp)
                                    )
                                },
                                label = { Text(stringResource(R.string.nav_settings)) },
                                modifier = Modifier.testTag("nav_settings")
                            )
                        }
                    }
                ) { innerPadding ->
                    NavHost(
                        navController = navController,
                        startDestination = ScanRoute
                    ) {
                        composable<ScanRoute> {
                            val vm: ScanViewModel = viewModel(factory = vmFactory)
                            val state by vm.uiState.collectAsStateWithLifecycle()

                            val lifecycleOwner = LocalLifecycleOwner.current
                            DisposableEffect(lifecycleOwner) {
                                val observer = LifecycleEventObserver { _, event ->
                                    if (event == Lifecycle.Event.ON_RESUME) {
                                        vm.refreshEnvironment()
                                    }
                                }
                                lifecycleOwner.lifecycle.addObserver(observer)
                                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                            }

                            ScanScreen(
                                uiState = state,
                                onStartScan = vm::startLanScan,
                                onOpenAddTarget = { vm.setAddTargetDialogVisible(true) },
                                onDismissAddTarget = { vm.setAddTargetDialogVisible(false) },
                                onSubmitManualTarget = vm::addManualPrivateTarget,
                                onSelectDevice = { dev ->
                                    navController.navigate(
                                        DeviceDetailRoute(
                                            targetIp = dev.ip,
                                            targetName = dev.hostname ?: if (dev.isGateway) "Router" else dev.ip,
                                            isRouter = dev.isGateway,
                                            macAddress = dev.macAddress,
                                            vendor = dev.vendor
                                        )
                                    )
                                },
                                contentPadding = innerPadding
                            )
                        }

                        composable<DeviceDetailRoute> { entry ->
                            val args = entry.toRoute<DeviceDetailRoute>()
                            val vm: DeviceTestViewModel = viewModel(factory = vmFactory)
                            val state by vm.uiState.collectAsStateWithLifecycle()

                            DeviceDetailScreen(
                                targetIp = args.targetIp,
                                targetName = args.targetName,
                                isRouter = args.isRouter,
                                macAddress = args.macAddress,
                                vendor = args.vendor,
                                uiState = state,
                                onBack = { navController.popBackStack() },
                                onRunPing = { count ->
                                    vm.runPing(args.targetIp, args.targetName, args.isRouter, count)
                                },
                                onRequestStress = { action ->
                                    vm.requestStressAction(args.targetIp, args.targetName, args.isRouter, action)
                                },
                                onConfirmOwnership = {
                                    vm.onOwnershipConfirmed(args.targetIp, args.targetName, args.isRouter)
                                },
                                onConfirmFloodWarning = {
                                    vm.onFloodWarningConfirmed(args.targetIp, args.targetName, args.isRouter)
                                },
                                onDismissDialogs = vm::dismissDialogs,
                                onStopTest = vm::stopTest,
                                onClearResult = vm::clearResult,
                                contentPadding = innerPadding
                            )
                        }

                        composable<RouterRoute> {
                            val context = LocalContext.current
                            val routerVm: RouterViewModel = viewModel(factory = vmFactory)
                            val labVm: DeviceTestViewModel = viewModel(factory = vmFactory)
                            val routerState by routerVm.uiState.collectAsStateWithLifecycle()
                            val labState by labVm.uiState.collectAsStateWithLifecycle()

                            val lifecycleOwner = LocalLifecycleOwner.current
                            DisposableEffect(lifecycleOwner) {
                                val observer = LifecycleEventObserver { _, event ->
                                    if (event == Lifecycle.Event.ON_RESUME) {
                                        routerVm.refreshGateway()
                                        labVm.refreshEnvironment()
                                    }
                                }
                                lifecycleOwner.lifecycle.addObserver(observer)
                                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                            }

                            RouterScreen(
                                routerState = routerState,
                                labState = labState,
                                onRefreshGateway = {
                                    routerVm.refreshGateway()
                                    labVm.refreshEnvironment()
                                },
                                onRunQuickCheck = routerVm::runQuickCapacityCheck,
                                onToggleRepeat = { enabled, mins ->
                                    routerVm.updateRepeatSchedule(context, enabled, mins)
                                },
                                onRunPing = { ip, name, count ->
                                    labVm.runPing(ip, name, isRouter = true, count = count)
                                },
                                onRequestStress = { ip, name, action ->
                                    labVm.requestStressAction(ip, name, isRouter = true, action = action)
                                },
                                onConfirmOwnership = { ip, name ->
                                    labVm.onOwnershipConfirmed(ip, name, isRouter = true)
                                },
                                onConfirmFloodWarning = { ip, name ->
                                    labVm.onFloodWarningConfirmed(ip, name, isRouter = true)
                                },
                                onDismissDialogs = labVm::dismissDialogs,
                                onStopTest = labVm::stopTest,
                                onClearResult = labVm::clearResult,
                                contentPadding = innerPadding
                            )
                        }

                        composable<SelfStressRoute> {
                            val vm: SelfStressViewModel = viewModel(factory = vmFactory)
                            val state by vm.uiState.collectAsStateWithLifecycle()

                            SelfStressScreen(
                                uiState = state,
                                onToggleCpu = vm::setCpuEnabled,
                                onToggleRam = vm::setRamEnabled,
                                onToggleStorage = vm::setStorageEnabled,
                                onSetThreads = vm::setCpuThreads,
                                onSetDuration = vm::setDurationSec,
                                onRequestStart = vm::requestStart,
                                onConfirmOwnership = vm::confirmOwnershipAndStart,
                                onDismissDialog = vm::dismissDialog,
                                onStopTest = vm::stopTest,
                                onClearResult = vm::clearResult,
                                contentPadding = innerPadding
                            )
                        }

                        composable<HistoryRoute> {
                            val vm: HistoryViewModel = viewModel(factory = vmFactory)
                            val state by vm.uiState.collectAsStateWithLifecycle()

                            HistoryScreen(
                                uiState = state,
                                onSelectFilter = vm::setFilter,
                                onOpenRun = { id -> navController.navigate(RunDetailRoute(id)) },
                                onBuildCsv = vm::buildCsv,
                                onBuildJson = vm::buildJson,
                                contentPadding = innerPadding
                            )
                        }

                        composable<RunDetailRoute> { entry ->
                            val args = entry.toRoute<RunDetailRoute>()
                            val vm: HistoryViewModel = viewModel(factory = vmFactory)
                            val runFlow = remember(args.runId) { vm.observeRun(args.runId) }
                            val run by runFlow.collectAsStateWithLifecycle(initialValue = null)

                            RunDetailScreen(
                                run = run,
                                decodeSeries = vm::decodeSeries,
                                onBuildCsv = vm::buildCsv,
                                onBuildJson = vm::buildJson,
                                onDelete = vm::deleteRun,
                                onBack = { navController.popBackStack() },
                                contentPadding = innerPadding
                            )
                        }

                        composable<SettingsRoute> {
                            val vm: SettingsViewModel = viewModel(factory = vmFactory)
                            val state by vm.uiState.collectAsStateWithLifecycle()

                            SettingsScreen(
                                uiState = state,
                                onSetStressDuration = vm::setStressDuration,
                                onSetFloodDuration = vm::setFloodDuration,
                                onSetMaxTemp = vm::setMaxTempCutoff,
                                onSetWifiOnlyFlood = vm::setWifiOnlyFlood,
                                onSetIperfPort = vm::setIperfPort,
                                onSaveHttpEndpoint = vm::saveHttpEndpoint,
                                onResetOwnershipAck = vm::resetSessionAcknowledgement,
                                onClearAllHistory = vm::clearAllHistory,
                                contentPadding = innerPadding
                            )
                        }
                    }
                }
            }
        }
    }
}
