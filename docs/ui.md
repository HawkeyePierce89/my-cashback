# App screens

The `:shared` module (package `ws.karmanov.mycashback.ui`) is the app: Compose Multiplatform screens on top of `CashbackStore` (see [Local storage](storage.md)), shared by Android and iOS. Everything the user sees is Russian. Every string comes from `shared/src/commonMain/composeResources/values/strings.xml`.

## Structure

| Package | What it holds |
|---|---|
| `ui` | `App(container)`, the root composable; `MainViewController()` and `createIosAppContainer()` in iosMain. |
| `ui.app` | `AppContainer`, `AppSession`, `AppClock`, the navigation (`Route`, `AppNavigation`), `HolderViewModel`, `LeaveGuard`, the theme, the screen scaffold and the message mapping. |
| `ui.common` | `UiMessage` and the formatting of percents and months. |
| `ui.overview` | The overview holder and screen. |
| `ui.banks` | The banks list and the bank screen. |
| `ui.editor` | The rule editor and its fields: bank, month, category picker and percent. |
| `ui.importing` | `ScreenshotSource`, `ImportLauncher`, `PendingImports` and the import confirmation. |

## Screens

### Overview

The start screen. It has no back arrow.

- **Title:** the shown month, such as "Декабрь 2026". The bank icon in the top bar ("Банки") opens the banks list.
- **Month switch:** two segments, the current month and the next one. They appear only while the next month has at least one rule. The overview shows the current month unless the user picked the next one. When the next month loses its last rule while it is shown, or the current month moves past the shown month, the overview falls back to the current month.
- **Search** ("Категория или банк"): the query reaches the store after a 300 ms debounce. Clearing it applies at once, and the clear button ("Очистить поиск") appears when there is text. When a non-blank query matches no group, the screen says "Ничего не найдено". See [Search](storage.md#search) for what matches.
- **Groups:** in the store's order, the base rate "Всё остальное" first. A group with one bank is one row: the category, the bank and the percent. A group with several banks has a header and one row per bank, ordered by percent, with the best offers emphasised. Tapping a row opens that bank's screen. Each row is announced as one description, such as "Такси, Альфа, 5%" or "Такси, Альфа, до 5%".
- **Hint:** "Нет категорий на этот месяц:" with one chip per bank that has no rule in the shown month. The search does not filter it. Tapping a chip starts "add", prefilled with that bank and the shown month.
- **Empty state:** when there are no banks at all, the screen explains that there are no cashback categories yet and offers "Добавить". The search, the month switch and the floating button are hidden. A bank without rules is not the empty state; it appears in the hint. Until both the bank list and the overview of the shown month have arrived (`loaded`), the screen shows only its title bar, so neither the empty state nor the list flashes on a guess.
- **"Добавить":** with a screenshot source, a dialog offers "Из скриншотов" and "Вручную". Without one, which is the case in both apps for now, it opens the manual editor directly.
- After an import is saved, the app returns to the overview and shows the month it was saved for (`AppContainer.requestOverviewMonth`, consumed by the overview). A delivered import can open over a rule editor or another confirmation; saving it returns to that draft instead, and the overview shows the saved month once the user gets back to it.

### Banks list and bank screen

- **Banks list** ("Банки"): every bank, the most recently used first. Tapping one opens its bank screen.
- **Bank screen:** the bank's rules for the shown month, the base rate first and then by title. It has the same month switch as the overview, shown while this bank has rules for the next month.
  - Tapping a rule opens the editor for it. The delete icon deletes the rule at once.
  - The floating button adds a rule, prefilled with this bank and the shown month.
  - **Rename** ("Переименовать банк"): a dialog with the name field. An empty name or a name another bank already has ("Банк «…» уже есть.") is shown inline under the field.
  - **Delete bank:** after a confirmation ("Удалить банк «…»?"), the bank and all its rules are deleted and the screen closes.
  - The screen also closes when the bank disappears for any other reason.

### Rule editor

"Новое правило" adds a rule. "Правило" edits one.

- **Bank:** a text field with suggestions while it is focused: the known banks whose folded name contains the folded text, the most recently used first. A new name creates the bank when the rule is saved.
- **Month:** two segments, the current month and the next one. Until the user picks one, the default is `importMonthChoice(today, bankHasRules(bank, current month))` from `:core`, and it is evaluated again whenever the bank changes. A manual pick, a prefilled month, and the month of an edited rule all count as picked, so they are not re-evaluated.
- **Category:** a button that opens the category picker sheet. The sheet searches through `CategoryCatalog.search`, with the base rate first and then Russian order. The typed text is resolved through `CategoryCatalog.resolve`, the same path the store uses on save:
  - a tolerant match the list does not show is offered as "Похоже на «…»";
  - text that matches no category is offered as "Новая категория «…»";
  - blank text offers nothing.
- **Percent:** accepts a comma or a dot, in the range above 0 and up to 100. Errors appear inline after the first edit or a save attempt.
- **"Ставка «до»":** the "up to" switch.
- **Replacement notice:** when another rule already occupies the bank, month and category (`store.ruleAt`), the editor warns that saving replaces it, naming it and its percent.
- **"Это правило уже удалено.":** shown when the edited rule is gone, with "Сохранить как новое". That action switches the editor to new-rule mode and keeps the input. See [Drafts across a month change](#drafts-across-a-month-change).
- **Saving:** the button is enabled except while a save runs. A save needs a non-blank bank, a selected month, a category and a valid percent. A tap while something is missing saves nothing and sets `showErrors`, which reveals every blocker inline: "Введите название банка.", "Выберите месяц." (an expired month keeps its own message), "Выберите категорию." under the category button, and the percent error. A new rule goes through `saveManualRule`, and an edit through `replaceRule`. Success closes the editor. Other errors appear in the snackbar.

### Import confirmation

This screen is reached only through a `ScreenshotSource`, so neither app shows it yet. The fixture-backed tests drive it.

1. `ImportLauncher.pick()` asks the source for screenshots and runs `CashbackImport.entries(pages)` (see [Import pipeline](import.md)).
2. An empty result opens the "Ничего не распознано" dialog. Its "Ввести вручную" button opens an empty manual editor.
3. Otherwise the entries are kept in `PendingImports` under a new id, and the app navigates to `ImportConfirmation(importId)`. The route carries only the id.
4. A cancelled pick does nothing. A failure shows a snackbar: "Не удалось открыть скриншот." for `IMAGE_UNREADABLE`, and "Не удалось распознать текст на скриншоте." for `RECOGNITION_FAILED`. Any unexpected exception from the source or the parser counts as `RECOGNITION_FAILED`.

The screen ("Проверьте категории") has:

- **Bank and month fields**, the same as the editor's, with the same month default.
- **One row per recognised entry**, checked when the entry was `selected`. Each row has:
  - the category, through the same picker;
  - the line "Распознано: …" when the OCR name differs from the category shown;
  - the percent and the "up to" switch;
  - a remove button;
  - a "Проверьте" marker for a tolerant match;
  - a "Новая" marker for a category the dictionary does not know;
  - "Повтор: сохранится {percent} из другой строки" on a checked row that the save drops because another checked row has the same category identity (`CategoryCatalog.resolve`, as the store computes it). The row kept follows the `saveImport` rule: the higher percent, the first row on a tie. The markers come from `importDuplicates` over the checked rows, so unchecked rows are ignored, and they update as rows are checked, edited or removed. Duplicates are marked, not blocked.
- **"Добавить строку"**, which adds an empty, checked row.

The save button is enabled except while a save runs. A save needs a non-blank bank, a selected month, at least one checked row, and a category and a valid percent on every checked row; unchecked rows are not validated. A tap while something is missing saves nothing and sets `showErrors`, which reveals every blocker inline: "Введите название банка." under the bank, "Выберите месяц." under the month (an expired month keeps its own message), "Отметьте хотя бы одну строку", "Выберите категорию." under a checked row's category button, and the percent error.

A valid save first counts the bank's rules for the month with `ruleCount`, at save time. When there are any, nothing is written yet: a dialog asks "Заменить {N} категорий банка «{bank}» на {month}?" (plural forms through `pluralStringResource`). "Заменить" (`confirmReplace()`) saves; "Отмена" (`cancelReplace()`) writes nothing and keeps the input. If the bank or the month changed while the dialog was open, confirming asks again for the new pair.

Saving maps each checked row to a `ConfirmedEntry` and calls `saveImport` with those rows only (see [Saving an import](storage.md#saving-an-import)). A recognised entry starts as `ImportedEntry.toConfirmedEntry()`: `Known(categoryId)` for a known category, `FreeText(displayName)` otherwise, with the OCR name as `recognizedName`. A row the user edited stores the edited category. On success the pending import is dropped, and the app pops to the overview, which shows the saved month. The pop stops at a rule editor or another confirmation under it, so a draft that a delivered import opened over is never dropped without its leave confirmation.

If the process was restarted, the pending entries are gone. The screen then says the recognised data is no longer available, and saving is blocked.

## Navigation

The routes are `@Serializable` types for navigation-compose (`ui/app/AppNavigation.kt`):

| Route | Screen |
|---|---|
| `Overview` | The start screen. |
| `Banks` | The banks list. |
| `BankDetail(bankId, month?)` | The bank screen. The overview passes its shown month; the screen starts on it when it is the next month and the bank has rules in it, otherwise on the current month. |
| `RuleEditor(ruleId?, bankText, month?)` | The editor: an edit of `ruleId`, or a new rule prefilled with the bank name and `month` (ISO "2026-12"). |
| `ImportConfirmation(importId, bankText, month?)` | The confirmation of the entries kept in `PendingImports` under `importId`, prefilled with the bank name and `month` (ISO "2026-12"). |

Routes carry no raw free text. The bank name of a prefill is kept in `bankText` as `RouteText.encode(name)`: lowercase hex of its UTF-8 bytes, "" for none. The routes decode it through their `bankName` accessor, so a bank named `null`, `%`, `/`, `#`, `?` or `50%/#1?` reaches the editor exactly.

Every user-triggered forward navigation (bank rows, the add buttons, rule rows, hint chips, the banks icon and the import outcome) goes through `navigateFrom(entry, route)`. It navigates only while `entry` is the top of the back stack and `RESUMED`, so a fast double tap pushes one screen and a tap during a transition does nothing. A picked import waits until the overview is resumed again before it opens the confirmation. A delivered import is not a tap and opens over whatever is on top.

### Back handling

- Every screen except the overview has a top-bar back arrow. On iOS, it is the back path that always works.
- On Android, system back and the back gesture, predictive back included, come from navigation-compose. The manifest sets `enableOnBackInvokedCallback`.
- On iOS, Compose Multiplatform delivers the edge-swipe back gesture to the navigation host and to the screens' back handlers.
- A pop only removes its own entry when that entry is on top, so a double tap or a repeated event never pops the screen below.
- The navigation acts on a screen's outcome (`Saved`, `Leave`, `Closed`) only while that screen is on top (`OutcomeEffect`). The holder keeps the outcome, so a save that finishes while a delivered import is open over it closes the saved screen when the user gets back to it; it never resurfaces as a draft that could be saved again.

The rule editor and the import confirmation must not lose input without asking. Both holders implement `LeaveGuarded`, and the `LeaveGuard` composable routes all three back paths through one holder action, `requestLeave()`. The three paths are the top-bar arrow, Android system back and gesture, and the iOS edge-swipe (through a back handler).

- Without changes, the holder emits `Leave` at once.
- With changes, it sets `confirmLeave`, and the screen shows "Выйти без сохранения?". "Выйти" calls `confirmLeave()`, which emits `Leave`. "Остаться" calls `cancelLeave()`, which keeps the input.
- The screen pops only when it receives `Leave`. Nothing in `LeaveGuard` pops the back stack itself.
- While a save runs, `requestLeave()` and `confirmLeave()` do nothing: the write may already be committing, so the save's own outcome (`Saved`, or an error that keeps the input) decides the screen. Leaving works again once a save fails.
- While a save runs, the rule editor and the import confirmation also lock their inputs: the fields, the month segments, the category picker, the row checks, "remove" and "add row" are disabled, and the holders ignore every input intent (`addRow()` returns null). The save writes the values taken when it started and closes the screen on success, so a change made meanwhile would otherwise be silently lost.

## State holders

Each screen has a plain-Kotlin state holder with no Compose and no `ViewModel` imports, such as `OverviewHolder(store, session, scope)`. A holder exposes:

- `state: StateFlow<…State>`, which the screen renders;
- intent methods, which the screen calls;
- `events` where the screen must act, such as `Saved`, `Leave` and `Closed`: the outcome of the screen, set once and kept for the life of the holder, so a collector that starts later still gets it; once there is an outcome, the rule editor and the import confirmation ignore `save()`;
- `UiMessage` values for the snackbar.

Composables only render state and forward intents.

- `HolderViewModel<T>(create: (CoroutineScope) -> T)` wraps any holder in a `ViewModel` and passes it `viewModelScope`. `rememberHolder { scope -> … }` creates it for the current navigation entry. The holder therefore survives Android configuration changes (rotation, a dark mode switch), which keeps the input, and it is cleared when the user leaves the screen.
- Tests build the holders directly, with a `TestScope`, an in-memory store and a fake clock.
- Holders never produce text. They emit `UiMessage` values (a sealed type), and the composable `messageText(UiMessage)` maps each one to a string resource through an exhaustive `when`. `StoreError.toUiMessage()` covers every `StoreError`, so a new store error does not compile until it is mapped. Holders also catch unexpected exceptions from store calls and flows and emit `UiMessage.StorageFailure`, so a storage failure shows a message instead of crashing. Every store read flow goes through `recoverReads` (`ui/common/RecoveringReads.kt`): a failure reports `StorageFailure` once per failure streak and re-subscribes after 1 s, 2 s, 4 s and so on, capped at 30 s; a delivered value ends the streak. The months-with-rules reads also pass a fallback (no months) for a failure before their first value, so the shown month is still resolved.

## App container, session and clock

### App container

`AppContainer(store, clock, screenshotSource: ScreenshotSource?)` holds what the whole app shares:

- `AppSession`;
- `PendingImports`, an in-memory map from an import id to the recognised entries;
- the overview month request that a saved import makes.

`App(container)` is the root composable.

- **Android:** `MyCashbackApplication` creates the container lazily, one per process, so a recreated Activity reuses it. `MainActivity` calls `enableEdgeToEdge()` and `setContent { App(container) }`. The manifest sets `windowSoftInputMode="adjustResize"` and a DayNight window theme.
- **iOS:** `MainViewController()` builds the container with `createIosAppContainer()`, which uses the real store, `SystemAppClock` and no screenshot source.

Building the container does no I/O. The database opens on the first read, on the store dispatcher.

### Clock

`fun interface AppClock { fun today(): LocalDate }` is the app's only date source. `SystemAppClock` reads `Clock.System` in the device's current time zone, and no other code reads the system clock. Tests use `FakeClock`, whose date they set.

### Session and the foreground cleanup

`AppSession(store, clock, scope)` holds the date state:

- `today: StateFlow<LocalDate>`;
- `currentMonth: StateFlow<YearMonth>`, the month of `today`, the first writable month;
- `cleanedMonth: StateFlow<YearMonth?>`, the completion signal: the month for which `deletePastMonths` last finished successfully, or null before the first success.

`App` calls `session.onForeground()` from `LifecycleStartEffect`. That covers the app start and every return to the foreground on both platforms: an Android Activity start, and the iOS app becoming active. `onForeground()` does the following:

1. reads the clock and publishes the new `today` and `currentMonth`;
2. calls `store.deletePastMonths(currentMonth)`;
3. sets `cleanedMonth` to that month only after the call returns successfully.

While the host stays `STARTED`, `App` also runs `session.watchDayChange()` in `repeatOnLifecycle(STARTED)`: it calls `onForeground()` every 60 s, so the date crossing midnight and the month changing are noticed without leaving the app.

A failed cleanup emits `UiMessage.StorageFailure`, leaves `cleanedMonth` unchanged and is retried on the next foreground. The call is idempotent: once the month is cleaned, or while its cleanup runs, a call for the same month starts nothing, so the extra start after a rotation does nothing.

Consumers that only need the month (the overview fallback, month expiry in the editor) observe `currentMonth`. Consumers that need to know what the cleanup deleted wait until `cleanedMonth == currentMonth`.

## Drafts across a month change

The editor and the confirmation observe `session.currentMonth`. When it changes while a draft is open:

- **The selected month is still writable** (it equals the new current month or the one after it): the selection is kept.
- **The selected month has expired:**
  - the selection is cleared and `monthExpired` is set. The screen says "Выбранный месяц уже прошёл. Выберите месяц заново.";
  - the rest of the input is kept;
  - saving is blocked until the user picks the current or the next month explicitly;
  - the default is not re-applied.
- **The edited rule was deleted by the cleanup:** the editor re-checks its rule through `store.rule(id)`, but only once the cleanup for the new month has completed, that is when `cleanedMonth` equals the new `currentMonth`. A month change alone never triggers the re-check, so it cannot run before `deletePastMonths` and wrongly find the rule still there.
  - When the re-check finds the rule gone, the editor sets `originalGone` and offers "Сохранить как новое" without any save attempt. A save that returns `RuleNotFound` does the same.
  - "Сохранить как новое" switches the editor to new-rule mode and keeps the input.

## Formatting and string resources

- `formatPercent(percent, upTo, percentPattern, upToPrefix)` gives "5%", "до 7%" and "1,5%". `formatMonth(month, names)` gives "Декабрь 2026" from the 12 nominative month names. Both take their patterns and names from resources as parameters, so they are tested without resources (`FormattingTest`).
- All app-authored text is in `shared/src/commonMain/composeResources/values/strings.xml`. It is Russian only, in the default locale. The generated `Res` class lives in `ws.karmanov.mycashback.ui.resources` and is internal to `:shared`.
- **Exception:** the launcher name "My Cashback" is the brand name. It is the Android `app_name` in `androidApp/src/main/res/values/strings.xml` and the iOS `CFBundleDisplayName` in `Info.plist`. It stays in English and is not renamed or translated.
- Android packages Compose resources only because `:shared` enables Android resources in its KMP library target (`androidResources { enable = true }`). Without that, the APK has no `strings.xml`, and every `stringResource` call fails at run time.
- **`:shared:verifyNoHardcodedText`** fails the build when any `.kt` file under `shared/src/*Main` contains a Cyrillic character, or passes a string literal straight to `Text(` or `contentDescription =`. `check` and `allTests` depend on it. To add text, add a `<string>` to `strings.xml` and use `stringResource(Res.string.…)`.

## Accessibility and look

- Material 3, with a light and a dark color scheme that follow `isSystemInDarkTheme()`.
- Every icon button has a Russian content description. Touch targets are at least 48 dp (the Material 3 defaults or `minimumInteractiveComponentSize()`).
- The category picker sheet uses its own drag handle, described by `picker_drag_handle` ("Маркер перемещения"). Material's default handle would take its description from the device language.
- Screens use `Scaffold` with the safe-drawing and IME insets. Lists use `LazyColumn` with stable keys: the rule id, the bank id and the group key.

## Screenshot source

The import entry point depends on one interface, in `ui/importing/ScreenshotSource.kt`. The next stage implements it on each platform:

```kotlin
interface ScreenshotSource {
    /** Lets the user pick one or more screenshots and returns their OCR pages. */
    suspend fun pickScreenshots(): ScreenshotResult
    /** Pages delivered from outside the app (the future share target), one list per import. */
    val deliveredPages: Flow<List<OcrPage>>
}
sealed interface ScreenshotResult {
    data class Pages(val pages: List<OcrPage>) : ScreenshotResult
    data object Cancelled : ScreenshotResult
    data class Failed(val reason: ScreenshotFailure) : ScreenshotResult
}
enum class ScreenshotFailure { IMAGE_UNREADABLE, RECOGNITION_FAILED }
```

An implementation must follow these rules:

- `pickScreenshots()` shows the platform picker and returns one `OcrPage` per screenshot, in the order the user picked them. Each page is converted as [Parser input](parser-input.md) describes. A closed picker returns `Cancelled`. A file that cannot be decoded returns `Failed(IMAGE_UNREADABLE)`. A failed OCR pass returns `Failed(RECOGNITION_FAILED)`. The app shows a Russian message for each reason. Exceptions are tolerated, and count as `RECOGNITION_FAILED`.
- `deliveredPages` emits one list of pages for each import that arrives from outside the app, and each emission follows the same path as a pick. A source with nothing to deliver returns `emptyFlow()`.
  - The root composition collects it. On Android it is collected again after every Activity recreation (rotation, process restore), so the flow must be hot, must not replay an import it already delivered, and should buffer deliveries made while no Activity is shown.
  - An exception from the flow shows `RECOGNITION_FAILED` once and stops delivery until the composition is recreated. Report a failed import as a value, not as an exception.
- It must not do networking.

To enable imports, pass the source to the container:

```kotlin
// Android, in MyCashbackApplication
AppContainer(createCashbackStore(this), SystemAppClock, screenshotSource = AndroidScreenshotSource(…))
// iOS, in createIosAppContainer
AppContainer(createCashbackStore(directory), SystemAppClock, screenshotSource = IosScreenshotSource(…))
```

With a non-null source, "Добавить" offers the choice between screenshots and manual entry, and `deliveredPages` is collected. With a null source, the import entry point is hidden.

"Добавить" from the overview hint carries a bank and a month (`AddPrefill`) into both branches: the manual editor, and through `Route.ImportConfirmation` the confirmation's bank and month fields (a prefilled month counts as picked by hand). "Enter by hand" after "nothing recognised" keeps it too. A delivered import has no prefill.

## Tests

The `:shared` tests run in `./gradlew allTests` (or `./gradlew :shared:allTests`):

- **Common tests** (`shared/src/commonTest`) run on the Android host and the iOS simulator. They cover:
  - every holder: `OverviewHolderTest`, `BanksHolderTest`, `BankDetailHolderTest`, `EditorFieldsTest`, `RuleEditorHolderTest`, `ImportConfirmationHolderTest`;
  - the session and its cleanup with a fake clock (`AppSessionTest`), the container (`AppContainerTest`), `PendingImports`, `UiMessage` and formatting;
  - the end-to-end import from the real OCR fixtures (`ImportEndToEndTest`): pages → `CashbackImport.entries` → confirmation → `saveImport` → overview.

  The tests build stores with `testStore()` (an in-memory SQLite driver through the public `createCashbackStore(openDriver, dispatcher)`), the time with `FakeClock`, and imports with `FakeScreenshotSource`. A Gradle task embeds the real fixtures from `core/fixtures/real/`.
- **Compose UI tests** (`shared/src/iosTest`) use `runComposeUiTest` on the iOS simulator, inside `iosSimulatorArm64Test`, which `allTests` runs. They drive the real `App(container)` with an in-memory store and a fake clock:
  - `AppShellUiTest` covers the start screen with text from resources, the banks list and the back arrow, and the foreground cleanup;
  - `MainPathsUiTest` covers adding a rule by hand from the empty state, search and "Ничего не найдено", deleting a rule on the bank screen, confirming a real-fixture import, an import from the overview hint prefilled with its bank, a delivered import saved over a dirty editor returning to that editor, a confirmation saved while a delivered import opens over it not coming back, and the leave confirmation through the actual back arrow;
  - `StoreWiringTest` checks that the real iOS container factory opens the database lazily.

  The simulator is "iPhone 17" by default. Pass `-PiosSimulatorDevice="<device name>"` to use another one.
- The Android host runs no Compose UI tests, because that would need Robolectric and `androidx.test` in `:shared`. Android is checked by hand on an emulator.

To run only the UI tests:

```sh
./gradlew :shared:iosSimulatorArm64Test --tests 'ws.karmanov.mycashback.ui.MainPathsUiTest'
./gradlew :shared:iosSimulatorArm64Test --tests 'ws.karmanov.mycashback.ui.AppShellUiTest'
```
