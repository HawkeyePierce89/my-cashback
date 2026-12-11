package ws.karmanov.mycashback.ui.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import kotlinx.coroutines.launch
import kotlinx.datetime.YearMonth
import kotlinx.serialization.Serializable
import ws.karmanov.mycashback.data.BankId
import ws.karmanov.mycashback.data.RuleId
import ws.karmanov.mycashback.ui.banks.BankDetailEvent
import ws.karmanov.mycashback.ui.banks.BankDetailHolder
import ws.karmanov.mycashback.ui.banks.BankDetailScreen
import ws.karmanov.mycashback.ui.banks.BanksHolder
import ws.karmanov.mycashback.ui.banks.BanksScreen
import ws.karmanov.mycashback.ui.common.UiMessage
import ws.karmanov.mycashback.ui.editor.RuleEditorEvent
import ws.karmanov.mycashback.ui.editor.RuleEditorHolder
import ws.karmanov.mycashback.ui.editor.RuleEditorScreen
import ws.karmanov.mycashback.ui.importing.ImportConfirmationEvent
import ws.karmanov.mycashback.ui.importing.ImportConfirmationHolder
import ws.karmanov.mycashback.ui.importing.ImportConfirmationScreen
import ws.karmanov.mycashback.ui.importing.ImportLauncher
import ws.karmanov.mycashback.ui.importing.ImportOutcome
import ws.karmanov.mycashback.ui.importing.NothingRecognisedDialog
import ws.karmanov.mycashback.ui.overview.AddPrefill
import ws.karmanov.mycashback.ui.overview.OverviewHolder
import ws.karmanov.mycashback.ui.overview.OverviewScreen

/** The app's screens, as type-safe navigation routes. */
sealed interface Route {
    /** The start screen. */
    @Serializable
    data object Overview : Route

    /** The banks list. */
    @Serializable
    data object Banks : Route

    /** The rules of one bank. */
    @Serializable
    data class BankDetail(val bankId: Long) : Route

    /**
     * The rule editor: edits rule [ruleId], or adds a rule when it is null, prefilled with [bankName]
     * and [month] (ISO "2026-12") when they are set.
     */
    @Serializable
    data class RuleEditor(val ruleId: Long? = null, val bankName: String? = null, val month: String? = null) : Route {
        companion object {
            /** A new rule with [prefill]. */
            fun new(prefill: AddPrefill): RuleEditor = RuleEditor(bankName = prefill.bankName, month = prefill.month?.toString())

            /** An edit of rule [id]. */
            fun edit(id: RuleId): RuleEditor = RuleEditor(ruleId = id.value)
        }
    }

    /** The confirmation of the import kept in [ws.karmanov.mycashback.ui.importing.PendingImports] under [importId]. */
    @Serializable
    data class ImportConfirmation(val importId: Long) : Route
}

/**
 * The navigation host and the app-wide effects that need it: the session's messages and the imports
 * delivered from outside the app ([ws.karmanov.mycashback.ui.importing.ScreenshotSource.deliveredPages]).
 */
@Composable
fun AppNavigation(container: AppContainer, navController: NavHostController = rememberNavController()) {
    var rootMessage by remember { mutableStateOf<UiMessage?>(null) }
    var nothingRecognised by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val importLauncher = remember(container) {
        container.screenshotSource?.let { ImportLauncher(it, container.pendingImports) }
    }
    val onImportOutcome by rememberUpdatedState { outcome: ImportOutcome ->
        when (outcome) {
            is ImportOutcome.Confirm -> navController.navigate(Route.ImportConfirmation(outcome.importId))
            ImportOutcome.NothingRecognised -> nothingRecognised = true
            ImportOutcome.Cancelled -> Unit
            is ImportOutcome.Failed -> rootMessage = outcome.message
        }
    }

    LaunchedEffect(container.session) { container.session.messages.collect { rootMessage = it } }
    LaunchedEffect(importLauncher) { importLauncher?.delivered?.collect { onImportOutcome(it) } }
    MessageEffect(rootMessage) { rootMessage = null }
    if (nothingRecognised) {
        NothingRecognisedDialog(
            onEnterByHand = {
                nothingRecognised = false
                navController.navigate(Route.RuleEditor())
            },
            onDismiss = { nothingRecognised = false },
        )
    }

    NavHost(navController = navController, startDestination = Route.Overview) {
        composable<Route.Overview> {
            val holder = rememberHolder { scope ->
                OverviewHolder(container.store, container.session, scope, hasScreenshotSource = importLauncher != null)
            }
            val requestedMonth by container.requestedOverviewMonth.collectAsState()
            LaunchedEffect(requestedMonth) {
                requestedMonth?.let { month ->
                    holder.showMonth(month)
                    container.consumeOverviewMonthRequest(month)
                }
            }
            OverviewScreen(
                holder = holder,
                onOpenBanks = { navController.navigate(Route.Banks) },
                onOpenBank = { navController.navigate(Route.BankDetail(it.value)) },
                onOpenEditor = { navController.navigate(Route.RuleEditor.new(it)) },
                onImport = importLauncher?.let { launcher -> { scope.launch { onImportOutcome(launcher.pick()) } } },
            )
        }
        composable<Route.Banks> { entry ->
            val holder = rememberHolder { scope -> BanksHolder(container.store, scope) }
            BanksScreen(
                holder = holder,
                onBack = { navController.popFrom(entry) },
                onOpenBank = { navController.navigate(Route.BankDetail(it.value)) },
            )
        }
        composable<Route.BankDetail> { entry ->
            val route = entry.toRoute<Route.BankDetail>()
            val holder = rememberHolder { scope ->
                BankDetailHolder(container.store, container.session, scope, BankId(route.bankId))
            }
            LaunchedEffect(holder) {
                holder.events.collect { event ->
                    when (event) {
                        BankDetailEvent.Closed -> navController.popFrom(entry)
                    }
                }
            }
            BankDetailScreen(
                holder = holder,
                onBack = { navController.popFrom(entry) },
                onEditRule = { navController.navigate(Route.RuleEditor.edit(it)) },
                onAddRule = { prefill -> navController.navigate(Route.RuleEditor.new(prefill)) },
            )
        }
        composable<Route.RuleEditor> { entry ->
            val route = entry.toRoute<Route.RuleEditor>()
            val holder = rememberHolder { scope ->
                RuleEditorHolder(
                    container.store,
                    container.session,
                    scope,
                    ruleId = route.ruleId?.let(::RuleId),
                    bankName = route.bankName,
                    month = route.month?.let(YearMonth::parse),
                )
            }
            LaunchedEffect(holder) {
                holder.events.collect { event ->
                    when (event) {
                        RuleEditorEvent.Saved, RuleEditorEvent.Leave -> navController.popFrom(entry)
                    }
                }
            }
            RuleEditorScreen(holder)
        }
        composable<Route.ImportConfirmation> { entry ->
            val route = entry.toRoute<Route.ImportConfirmation>()
            val holder = rememberHolder { scope ->
                ImportConfirmationHolder(container.store, container.session, scope, container.pendingImports, route.importId)
            }
            LaunchedEffect(holder) {
                holder.events.collect { event ->
                    when (event) {
                        is ImportConfirmationEvent.Saved -> {
                            container.requestOverviewMonth(event.month)
                            navController.popBackStack(Route.Overview, inclusive = false)
                        }
                        ImportConfirmationEvent.Leave -> navController.popFrom(entry)
                    }
                }
            }
            ImportConfirmationScreen(holder)
        }
    }
}

/**
 * Pops [entry] when it is the top of the back stack, and does nothing otherwise, so a repeated
 * signal (a double tap, a second event) never pops the screen below.
 */
private fun NavHostController.popFrom(entry: NavBackStackEntry) {
    if (currentBackStackEntry?.id == entry.id) popBackStack()
}
