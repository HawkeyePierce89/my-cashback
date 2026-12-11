@file:OptIn(ExperimentalMaterial3Api::class)

package ws.karmanov.mycashback.ui.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import ws.karmanov.mycashback.core.category.Category
import ws.karmanov.mycashback.core.category.CategoryDictionary
import ws.karmanov.mycashback.data.CategoryResolution
import ws.karmanov.mycashback.ui.resources.Res
import ws.karmanov.mycashback.ui.resources.ic_close
import ws.karmanov.mycashback.ui.resources.ic_search
import ws.karmanov.mycashback.ui.resources.overview_search_clear
import ws.karmanov.mycashback.ui.resources.picker_drag_handle
import ws.karmanov.mycashback.ui.resources.picker_match
import ws.karmanov.mycashback.ui.resources.picker_new
import ws.karmanov.mycashback.ui.resources.picker_search

/** Test tags of the category picker sheet. */
object PickerTags {
    const val SEARCH = "category-search"
    const val NEW = "category-new"
    const val RESOLVED = "category-resolved"

    /** The suggestion row of dictionary category [id]. */
    fun suggestion(id: String): String = "category-$id"
}

/**
 * The category picker: a search field over the dictionary with the matching categories under it,
 * the base rate first.
 *
 * Typed text that resolves to a dictionary category the search does not list (a tolerant match of a
 * misread name) is offered as that category; text that names no category is offered as a new one.
 * Picking a category or the new one closes the sheet through [onDismiss].
 *
 * @param picker the picker state; [onTextChange] and [onPick] update it in the holder.
 */
@Composable
fun CategoryPickerSheet(
    picker: CategoryPicker,
    onTextChange: (String) -> Unit,
    onPick: (Category) -> Unit,
    onDismiss: () -> Unit,
) {
    val pickAndClose = { category: Category ->
        onPick(category)
        onDismiss()
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        // The sheet opens fully: the search field and the list need the room.
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
        dragHandle = { SheetDragHandle() },
    ) {
        OutlinedTextField(
            value = picker.text,
            onValueChange = onTextChange,
            label = { Text(stringResource(Res.string.picker_search)) },
            leadingIcon = { Icon(painterResource(Res.drawable.ic_search), contentDescription = null) },
            trailingIcon = {
                if (picker.text.isNotEmpty()) {
                    IconButton(onClick = { onTextChange("") }) {
                        Icon(
                            painterResource(Res.drawable.ic_close),
                            contentDescription = stringResource(Res.string.overview_search_clear),
                        )
                    }
                }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (picker.choice != null) onDismiss() }),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag(PickerTags.SEARCH),
        )
        LazyColumn(Modifier.fillMaxWidth().imePadding()) {
            val resolution = picker.resolution
            if (picker.picked == null) {
                when (resolution) {
                    is CategoryResolution.Known -> if (resolution.category !in picker.suggestions) {
                        item(key = "resolved") {
                            ListItem(
                                supportingContent = { Text(stringResource(Res.string.picker_match, picker.text.trim())) },
                                modifier = Modifier
                                    .testTag(PickerTags.RESOLVED)
                                    .clickable { pickAndClose(resolution.category) },
                            ) { Text(resolution.category.displayName) }
                        }
                    }
                    is CategoryResolution.New -> item(key = "new") {
                        ListItem(
                            modifier = Modifier.testTag(PickerTags.NEW).clickable(onClick = onDismiss),
                        ) { Text(stringResource(Res.string.picker_new, resolution.displayName)) }
                    }
                    CategoryResolution.Empty -> Unit
                }
            }
            items(picker.suggestions, key = { it.id }) { category ->
                val isPicked = picker.category == category
                ListItem(
                    modifier = Modifier
                        .testTag(PickerTags.suggestion(category.id))
                        .clickable { pickAndClose(category) },
                ) {
                    Text(
                        category.displayName,
                        fontWeight = if (isPicked) FontWeight.Bold else null,
                        color = if (category.id == CategoryDictionary.BASE_RATE_ID) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                }
            }
        }
    }
}

/**
 * The look of Material's default drag handle with the description taken from the app resources.
 * The default one is described in the device language, which need not be Russian.
 */
@Composable
private fun SheetDragHandle() {
    val description = stringResource(Res.string.picker_drag_handle)
    Surface(
        modifier = Modifier.padding(vertical = 22.dp).semantics { contentDescription = description },
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        Box(Modifier.size(width = 32.dp, height = 4.dp))
    }
}
