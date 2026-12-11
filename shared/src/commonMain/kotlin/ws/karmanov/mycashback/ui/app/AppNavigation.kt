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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.withResumed
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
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

    /**
     * The rules of one bank, starting on [month] (ISO "2026-12") when it is set and writable for the
     * bank screen (see [BankDetailHolder]); otherwise on the current month.
     */
    @Serializable
    data class BankDetail(val bankId: Long, val month: String? = null) : Route

    /**
     * The rule editor: edits rule [ruleId], or adds a rule when it is null, prefilled with the bank
     * name in [bankText] ([RouteText]-encoded, "" for none) and [month] (ISO "2026-12") when they are set.
     */
    @Serializable
    data class RuleEditor(val ruleId: Long? = null, val bankText: String = "", val month: String? = null) : Route {
        /** The decoded bank name of the prefill; null when there is none. */
        val bankName: String? get() = RouteText.decode(bankText)

        companion object {
            /** A new rule with [prefill]. */
            fun new(prefill: AddPrefill): RuleEditor =
                RuleEditor(bankText = RouteText.encode(prefill.bankName), month = prefill.month?.toString())

            /** An edit of rule [id]. */
            fun edit(id: RuleId): RuleEditor = RuleEditor(ruleId = id.value)
        }
    }

    /**
     * The confirmation of the import kept in [ws.karmanov.mycashback.ui.importing.PendingImports] under
     * [importId], prefilled with the bank name in [bankText] ([RouteText]-encoded, "" for none) and
     * [month] (ISO "2026-12") when they are set.
     */
    @Serializable
    data class ImportConfirmation(val importId: Long, val bankText: String = "", val month: String? = null) : Route {
        /** The decoded bank name of the prefill; null when there is none. */
        val bankName: String? get() = RouteText.decode(bankText)

        companion object {
            /** The confirmation of import [importId] with [prefill]. */
            fun of(importId: Long, prefill: AddPrefill): ImportConfirmation =
                ImportConfirmation(importId, RouteText.encode(prefill.bankName), prefill.month?.toString())
        }
    }
}

/**
 * The navigation host and the app-wide effects that need it: the session's messages and the imports
 * delivered from outside the app ([ws.karmanov.mycashback.ui.importing.ScreenshotSource.deliveredPages]).
 */
@Composable
fun AppNavigation(container: AppContainer, navController: NavHostController = rememberNavController()) {
    var rootMessage by remember { mutableStateOf<UiMessage?>(null) }
    // The import that recognised nothing, for "enter by hand"; null when no dialog.
    var nothingRecognised by remember { mutableStateOf<NothingRecognised?>(null) }
    val scope = rememberCoroutineScope()
    val importLauncher = remember(container) {
        container.screenshotSource?.let { ImportLauncher(it, container.pendingImports) }
    }
    // [from] is the screen the user picked the screenshots on, or null for a delivered import, which
    // is not a tap on any screen and opens over whatever is on top.
    val onImportOutcome by rememberUpdatedState { outcome: ImportOutcome, prefill: AddPrefill, from: NavBackStackEntry? ->
        when (outcome) {
            is ImportOutcome.Confirm -> {
                val route = Route.ImportConfirmation.of(outcome.importId, prefill)
                if (from != null) navController.navigateFrom(from, route) else navController.navigate(route)
            }
            ImportOutcome.NothingRecognised -> nothingRecognised = NothingRecognised(prefill, from)
            ImportOutcome.Cancelled -> Unit
            is ImportOutcome.Failed -> rootMessage = outcome.message
        }
    }

    LaunchedEffect(container.session) { container.session.messages.collect { rootMessage = it } }
    LaunchedEffect(importLauncher) { importLauncher?.delivered?.collect { onImportOutcome(it, AddPrefill(), null) } }
    MessageEffect(rootMessage) { rootMessage = null }
    nothingRecognised?.let { shown ->
        NothingRecognisedDialog(
            onEnterByHand = {
                nothingRecognised = null
                val route = Route.RuleEditor.new(shown.prefill)
                val from = shown.from ?: navController.currentBackStackEntry
                if (from != null) navController.navigateFrom(from, route)
            },
            onDismiss = { nothingRecognised = null },
        )
    }

    NavHost(navController = navController, startDestination = Route.Overview) {
        composable<Route.Overview> { entry ->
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
                onOpenBanks = { navController.navigateFrom(entry, Route.Banks) },
                onOpenBank = {
                    navController.navigateFrom(entry, Route.BankDetail(it.value, holder.state.value.month.toString()))
                },
                onOpenEditor = { navController.navigateFrom(entry, Route.RuleEditor.new(it)) },
                onImport = importLauncher?.let { launcher ->
                    { prefill ->
                        scope.launch {
                            val outcome = launcher.pick()
                            // The picker covers the app; its result can arrive before the overview is
                            // resumed again, and navigateFrom would drop the navigation then.
                            entry.lifecycle.withResumed { onImportOutcome(outcome, prefill, entry) }
                        }
                    }
                },
            )
        }
        composable<Route.Banks> { entry ->
            val holder = rememberHolder { scope -> BanksHolder(container.store, scope) }
            BanksScreen(
                holder = holder,
                onBack = { navController.popFrom(entry) },
                onOpenBank = { navController.navigateFrom(entry, Route.BankDetail(it.value)) },
            )
        }
        composable<Route.BankDetail> { entry ->
            val route = entry.toRoute<Route.BankDetail>()
            val holder = rememberHolder { scope ->
                BankDetailHolder(
                    container.store,
                    container.session,
                    scope,
                    BankId(route.bankId),
                    month = route.month?.let(YearMonth::parse),
                )
            }
            OutcomeEffect(navController, entry, holder.events) { event ->
                when (event) {
                    BankDetailEvent.Closed -> navController.popFrom(entry)
                }
            }
            BankDetailScreen(
                holder = holder,
                onBack = { navController.popFrom(entry) },
                onEditRule = { navController.navigateFrom(entry, Route.RuleEditor.edit(it)) },
                onAddRule = { prefill -> navController.navigateFrom(entry, Route.RuleEditor.new(prefill)) },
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
            OutcomeEffect(navController, entry, holder.events) { event ->
                when (event) {
                    RuleEditorEvent.Saved, RuleEditorEvent.Leave -> navController.popFrom(entry)
                }
            }
            RuleEditorScreen(holder)
        }
        composable<Route.ImportConfirmation> { entry ->
            val route = entry.toRoute<Route.ImportConfirmation>()
            val holder = rememberHolder { scope ->
                ImportConfirmationHolder(
                    container.store,
                    container.session,
                    scope,
                    container.pendingImports,
                    route.importId,
                    bankName = route.bankName,
                    month = route.month?.let(YearMonth::parse),
                )
            }
            OutcomeEffect(navController, entry, holder.events) { event ->
                when (event) {
                    is ImportConfirmationEvent.Saved -> {
                        container.requestOverviewMonth(event.month)
                        navController.popAfterImportSave(entry)
                    }
                    ImportConfirmationEvent.Leave -> navController.popFrom(entry)
                }
            }
            ImportConfirmationScreen(holder)
        }
    }
}

/**
 * Acts on the [outcome] of the screen in [entry] once the screen has one and [entry] is the top of
 * the back stack. The holder keeps its outcome, so an outcome reached while another screen is on top
 * (an import delivered during a save) is acted on when the user gets back to [entry], instead of
 * being lost and leaving a finished screen on the back stack.
 */
@Composable
private fun <T : Any> OutcomeEffect(
    navController: NavHostController,
    entry: NavBackStackEntry,
    outcome: Flow<T>,
    onOutcome: (T) -> Unit,
) {
    val act by rememberUpdatedState(onOutcome)
    LaunchedEffect(entry, outcome) {
        combine(outcome, navController.currentBackStackEntryFlow) { result, top -> result.takeIf { top.id == entry.id } }
            .filterNotNull()
            .collect { act(it) }
    }
}

/** An import that recognised nothing: its [prefill], and the screen it was picked on ([from]). */
private data class NothingRecognised(val prefill: AddPrefill, val from: NavBackStackEntry?)

/**
 * Navigates to [route] only while [entry] is the top of the back stack and resumed, and does nothing
 * otherwise. Every user-triggered forward navigation goes through it: a fast double tap navigates
 * once (after the first, [entry] is no longer on top), and a tap during a screen transition (the
 * entry is only started then) or on a screen being left does nothing.
 */
fun NavHostController.navigateFrom(entry: NavBackStackEntry, route: Route) {
    if (currentBackStackEntry?.id != entry.id) return
    if (entry.lifecycle.currentState != Lifecycle.State.RESUMED) return
    navigate(route)
}

/**
 * Pops [entry] when it is the top of the back stack, and does nothing otherwise, so a repeated
 * signal (a double tap, a second event) never pops the screen below.
 */
private fun NavHostController.popFrom(entry: NavBackStackEntry) {
    if (currentBackStackEntry?.id == entry.id) popBackStack()
}

/**
 * After the import in [entry] was saved: pops it and the screens under it back to the overview, but
 * stops at a rule editor or another import confirmation. A delivered import can open over such a
 * draft, and the draft must not be dropped without its [LeaveGuard] confirmation; the overview shows
 * the saved month once the user gets back to it. Does nothing when [entry] is not the top.
 */
private fun NavHostController.popAfterImportSave(entry: NavBackStackEntry) {
    if (currentBackStackEntry?.id != entry.id) return
    popBackStack()
    while (true) {
        val top = currentBackStackEntry?.destination ?: return
        if (top.hasRoute<Route.Overview>() || top.hasRoute<Route.RuleEditor>() || top.hasRoute<Route.ImportConfirmation>()) return
        if (!popBackStack()) return
    }
}
