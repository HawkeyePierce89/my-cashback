package ws.karmanov.mycashback.ui.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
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
import ws.karmanov.mycashback.ui.importing.ImportOutcome
import ws.karmanov.mycashback.ui.importing.ImportSession
import ws.karmanov.mycashback.ui.importing.ImportSessionDialogs
import ws.karmanov.mycashback.ui.importing.ImportState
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
 * The navigation host and the app-wide effects that need it: the session's messages and the
 * screenshot import ([ws.karmanov.mycashback.ui.importing.ImportSession]) with its dialogs.
 */
@Composable
fun AppNavigation(container: AppContainer, navController: NavHostController = rememberNavController()) {
    var rootMessage by remember { mutableStateOf<UiMessage?>(null) }
    // The import that recognised nothing, for "enter by hand"; null when no dialog. The import is
    // consumed when the dialog opens, so the dialog is saved to outlive an Activity recreation.
    var nothingRecognised by rememberSaveable(stateSaver = NothingRecognised.Saver) { mutableStateOf<NothingRecognised?>(null) }
    val importSession = container.importSession

    LaunchedEffect(container.session) { container.session.messages.collect { rootMessage = it } }
    if (importSession != null) {
        val importState by importSession.state.collectAsState()
        ImportSessionDialogs(importState, importSession)
        ImportOutcomeEffect(navController, importSession) { finished, top ->
            when (val outcome = finished.outcome) {
                is ImportOutcome.Confirm -> navController.navigateFrom(top, Route.ImportConfirmation.of(outcome.importId, finished.prefill))
                ImportOutcome.NothingRecognised -> nothingRecognised = NothingRecognised.of(finished.prefill, top)
                is ImportOutcome.Failed -> rootMessage = outcome.message
            }
        }
    }
    MessageEffect(rootMessage) { rootMessage = null }
    nothingRecognised?.let { shown ->
        NothingRecognisedDialog(
            onEnterByHand = {
                nothingRecognised = null
                // The screen it was shown over, if it is still on top (after a recreation the entry
                // is a new object with the same id).
                navController.currentBackStackEntry?.takeIf { it.id == shown.fromId }?.let { from ->
                    navController.navigateFrom(from, Route.RuleEditor.new(shown.prefill))
                }
            },
            onDismiss = { nothingRecognised = null },
        )
    }

    NavHost(navController = navController, startDestination = Route.Overview) {
        composable<Route.Overview> { entry ->
            val holder = rememberHolder { scope ->
                OverviewHolder(container.store, container.session, scope, hasScreenshotSource = importSession != null)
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
                onImport = importSession?.let { session -> session::pick },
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

/**
 * Acts on a finished import of [session] once the screen on top of the back stack is resumed, then
 * consumes it. The picker covers the app, and its result can arrive before the screen under it is
 * resumed again; [navigateFrom] would drop the navigation then. The import runs for the life of the
 * process, so a result reached during an Android Activity recreation is acted on by the new host.
 * The screen on top is the one the user picked on, or for a delivered import whatever is shown.
 */
@Composable
private fun ImportOutcomeEffect(
    navController: NavHostController,
    session: ImportSession,
    onFinished: (ImportState.Finished, NavBackStackEntry) -> Unit,
) {
    val act by rememberUpdatedState(onFinished)
    LaunchedEffect(navController, session) {
        combine(session.state, navController.currentBackStackEntryFlow) { state, top ->
            (state as? ImportState.Finished)?.let { it to top }
        }.collectLatest { pair ->
            val (finished, top) = pair ?: return@collectLatest
            try {
                top.lifecycle.withResumed { }
            } catch (e: CancellationException) {
                // The screen was destroyed while waiting: the next top acts instead, unless this
                // effect itself is being cancelled.
                currentCoroutineContext().ensureActive()
                return@collectLatest
            }
            // Still the same import: a cancel or another effect may have consumed it meanwhile.
            if (session.state.value != finished) return@collectLatest
            act(finished, top)
            session.consume()
        }
    }
}

/**
 * An import that recognised nothing: the bank name and month (ISO "2026-12") of its prefill, and the
 * id of the back stack entry on top when it finished ([fromId]).
 */
private data class NothingRecognised(val bankName: String?, val month: String?, val fromId: String) {
    val prefill: AddPrefill get() = AddPrefill(bankName, month?.let(YearMonth::parse))

    companion object {
        fun of(prefill: AddPrefill, from: NavBackStackEntry) =
            NothingRecognised(prefill.bankName, prefill.month?.toString(), from.id)

        /** Saves the shown dialog as a list of strings; no dialog saves nothing. */
        val Saver = Saver<NothingRecognised?, List<String?>>(
            save = { shown -> shown?.let { listOf(it.fromId, it.bankName, it.month) } },
            restore = { saved -> NothingRecognised(fromId = saved[0]!!, bankName = saved[1], month = saved[2]) },
        )
    }
}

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
