package com.mekinial.karte

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.mekinial.karte.core.FoundPlace
import com.mekinial.karte.core.KnownPlaces
import com.mekinial.karte.core.LatLng
import com.mekinial.karte.core.Place
import com.mekinial.karte.core.PlaceSearch
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Choosing a place for a new meet: search by name, or pick a popular one. [near] is a place already
 * chosen for this meet, so results around it come first. [onPick] gets null for "No stop".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaceSheet(title: String, near: LatLng?, optional: Boolean, onPick: (Place?) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        PlaceChooser(title, near, optional, onPick)
    }
}

/** What's in the sheet. On its own, because the sheet is its own window with its own keyboard. */
@Composable
private fun PlaceChooser(title: String, near: LatLng?, optional: Boolean, onPick: (Place?) -> Unit) {
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf<Job?>(null) }
    // What the last search found: null before one, or when it failed.
    var found by remember { mutableStateOf<List<FoundPlace>?>(null) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current

    // Once per tap on Search, never while typing: the server is a free, shared one.
    fun search() {
        if (!PlaceSearch.canSearch(query)) return
        keyboard?.hide()
        searching?.cancel()
        searching = scope.launch {
            val answer = PlaceSearch.find(query, near)
            found = answer
            failed = answer == null
            searching = null
        }
    }

    Column(Modifier.fillMaxHeight(0.92f).readableWidth().padding(horizontal = 16.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                query,
                { query = it.take(100) },
                placeholder = { Text(PlaceSearch.HINT, maxLines = 1) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { search() }),
                modifier = Modifier.weight(1f),
            )
            Button(onClick = ::search, enabled = PlaceSearch.canSearch(query) && searching == null, modifier = Modifier.heightIn(min = 52.dp)) {
                if (searching != null) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text("Search")
            }
        }
        val results = found
        LazyColumn(Modifier.fillMaxWidth().navigationBarsPadding(), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (failed) item { Text(PlaceSearch.FAILED, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 8.dp)) }
            if (results != null) {
                if (results.isEmpty()) {
                    item { Text(PlaceSearch.NOTHING, modifier = Modifier.padding(vertical = 8.dp)) }
                } else {
                    items(results) { PlaceRow(it.title, it.detail) { onPick(it.place) } }
                    item {
                        Text(PlaceSearch.CREDIT, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 10.dp))
                    }
                }
            }
            if (results.isNullOrEmpty()) {
                if (optional) item { PlaceRow("No stop", "") { onPick(null) } }
                item { Column(Modifier.padding(top = 12.dp, bottom = 4.dp)) { SectionLabel(PlaceSearch.POPULAR) } }
                items(KnownPlaces.all) { place -> PlaceRow(place.name, "") { onPick(place) } }
            }
        }
    }
}

@Composable
private fun PlaceRow(name: String, detail: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 52.dp).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(name, style = MaterialTheme.typography.bodyLarge)
        if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
