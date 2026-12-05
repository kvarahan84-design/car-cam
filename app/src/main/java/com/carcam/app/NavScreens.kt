package com.carcam.app

import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.LinearEasing
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date
import java.util.Locale

private val Turn = Color(0xFF14532D)

private fun minutes(seconds: Double): String {
    val m = ((seconds + 30) / 60).toInt().coerceAtLeast(1)
    return if (m < 60) "$m min" else "${m / 60} h ${m % 60} min"
}

private fun arrival(seconds: Double) =
    clockFormat(TIME).format(Date(System.currentTimeMillis() + (seconds * 1000).toLong()))

/** The coming turn, large enough to read at a glance. */
@Composable
fun TurnBanner(nav: NavState, units: Units, modifier: Modifier = Modifier) {
    val route = nav.route
    val progress = nav.progress
    Row(
        modifier.clip(RoundedCornerShape(16.dp)).background(Turn).padding(horizontal = 12.dp, vertical = 10.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        val step = if (route != null && progress != null) route.steps[progress.step] else null
        when {
            nav.phase == NavPhase.ARRIVED -> Text("You have arrived", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            step == null || progress == null -> Text(nav.message ?: "Finding a route…", color = Color.White, fontSize = 15.sp)
            else -> {
                Image(
                    painterResource(if (step.type == "arrive") R.drawable.ic_flag else R.drawable.ic_arrow), null,
                    Modifier.size(34.dp).rotate(if (step.type == "arrive") 0f else step.angle),
                )
                Column {
                    Text(units.short(progress.toStep), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        nav.message ?: step.instruction, color = Color.White, fontSize = 13.sp, lineHeight = 16.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Time and distance left, the voice switch and the way out. */
@Composable
fun TripBar(nav: NavState, units: Units, voice: (Boolean) -> Unit, end: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.card().padding(horizontal = 12.dp, vertical = 9.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            val progress = nav.progress
            if (nav.phase == NavPhase.DRIVING && progress != null) {
                // Where this is going, so that it never has to be remembered.
                nav.to?.let {
                    Text(
                        "To " + listOf(it.name, it.detail).filter(String::isNotBlank).joinToString(", "),
                        color = Violet, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Text("${minutes(progress.secondsLeft)} · ${units.distance(progress.metersLeft)}", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text("Arrive about ${arrival(progress.secondsLeft)} without traffic", color = Dim, fontSize = 11.sp, maxLines = 1)
            } else {
                Text(nav.to?.name.orEmpty(), color = Color.White, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(nav.to?.detail.orEmpty(), color = Dim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(
            Modifier.size(38.dp).clip(CircleShape).background(Edge).clickable { voice(!nav.voice) }
                .semantics { contentDescription = if (nav.voice) "Voice on" else "Voice off" },
            Alignment.Center,
        ) { Image(painterResource(if (nav.voice) R.drawable.ic_volume else R.drawable.ic_volume_off), null, Modifier.size(20.dp)) }
        Text(
            if (nav.phase == NavPhase.ARRIVED) "Done" else "End", color = Color(0xFFFF8A83), fontSize = 13.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.clip(RoundedCornerShape(18.dp)).border(1.dp, Color(0xFFFF453A), RoundedCornerShape(18.dp))
                .clickable(onClick = end).padding(horizontal = 16.dp, vertical = 9.dp),
        )
    }
}

@Composable
fun NavigateButton(modifier: Modifier, open: () -> Unit) {
    Row(
        modifier.padding(8.dp).clip(RoundedCornerShape(24.dp)).background(Primary).clickable(onClick = open)
            .padding(horizontal = 18.dp, vertical = 11.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Icon(R.drawable.ic_navigate, Color.White, 16.dp)
        Text("Navigate", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

private enum class Saving { NOTHING, HOME, WORK }

/** Type an address, or pick home, work or somewhere driven to before. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SearchPanel(near: Fix?, units: Units, go: (Place) -> Unit, close: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val places = remember { Places(context) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val keyboard = LocalFocusManager.current
    var field by remember { mutableStateOf(TextFieldValue("")) }
    val query = field.text
    val clipboard = LocalClipboardManager.current
    /** What was last looked up in full, which later guesses must not replace. */
    var looked by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf<List<Place>?>(null) }
    var searching by remember { mutableStateOf(false) }
    /** Guesses are on their way for what has just been typed. */
    var guessing by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(Saving.NOTHING) }
    /** Counts changes to the saved places, so that they are read again. */
    var changed by remember { mutableIntStateOf(0) }
    var done by remember { mutableStateOf<String?>(null) }
    val home = remember(changed) { places.home }
    val work = remember(changed) { places.work }
    val recent = remember(changed) { places.recent }
    val favourites = remember(changed) { places.favourites }
    fun favourite(place: Place) {
        places.toggleFavourite(place)
        changed++
    }

    // Guesses appear while typing, once the typing pauses; at most about one request a second.
    LaunchedEffect(query) {
        guessing = false
        val typed = query.trim()
        if (typed == looked) return@LaunchedEffect
        looked = null
        problem = null
        if (typed.length < 3) {
            results = null
            return@LaunchedEffect
        }
        guessing = true
        delay(700)
        val found = if (typed == looked) null
        else withContext(Dispatchers.IO) { runCatching { Places.suggest(typed, near) } }
        guessing = false
        if (found == null) return@LaunchedEffect
        if (typed == looked) return@LaunchedEffect
        found.onSuccess { results = it }
        if (found.isFailure) problem = "No suggestions right now. Press Search to look it up."
    }

    /** The phone's own lookup, which is better with exact house numbers, ahead of the guesses. */
    fun search() {
        if (query.isBlank() || searching) return
        keyboard.clearFocus()
        searching = true
        problem = null
        val typed = field.text.trim()
        looked = typed
        scope.launch {
            val (found, guessed) = withContext(Dispatchers.IO) {
                runCatching { Places.search(context, typed, near) } to runCatching { Places.suggest(typed, near) }
            }
            searching = false
            if (typed != field.text.trim()) return@launch
            results = Places.rank(typed, found.getOrNull().orEmpty() + guessed.getOrNull().orEmpty(), near)
            problem = if (found.isFailure && guessed.isFailure) "The search didn't work. Check the internet connection." else null
        }
    }

    fun paste() {
        val copied = Places.tidy(clipboard.getText()?.text.orEmpty())
        if (copied.isEmpty()) {
            problem = "Nothing copied yet."
            return
        }
        field = TextFieldValue(copied, TextRange(copied.length))
        search()
    }

    fun keep(kind: Saving, place: Place?) {
        when (kind) {
            Saving.HOME -> places.home = place
            Saving.WORK -> places.work = place
            Saving.NOTHING -> return
        }
        val name = if (kind == Saving.HOME) "Home" else "Work"
        done = if (place == null) "$name removed." else "$name saved."
        changed++
    }

    /** Starts asking for the address of Home or Work. */
    fun ask(kind: Saving) {
        saving = kind
        done = null
        field = TextFieldValue("")
        focus.requestFocus()
    }

    fun pick(place: Place) {
        if (saving == Saving.NOTHING) return go(place)
        keep(saving, place)
        saving = Saving.NOTHING
        field = TextFieldValue("")
        keyboard.clearFocus()
    }

    Column(modifier, Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().card(24.dp).border(2.dp, Primary, RoundedCornerShape(24.dp)).padding(start = 14.dp, end = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("‹", color = Color.White, fontSize = 24.sp, modifier = Modifier.clickable(onClick = close).padding(end = 12.dp, bottom = 4.dp).semantics { contentDescription = "Close search" })
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) Text(
                    modifier = Modifier.padding(vertical = 13.dp), text =
                    when (saving) {
                        Saving.HOME -> "Your home address"
                        Saving.WORK -> "Your work address"
                        Saving.NOTHING -> "Address or place"
                    },
                    color = Dim, fontSize = 15.sp,
                )
                BasicTextField(
                    // The padding is inside the field, so that holding anywhere on the bar offers Paste.
                    field, { field = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
                    decorationBox = { inner -> Box(Modifier.padding(vertical = 13.dp)) { inner() } },
                    textStyle = TextStyle(color = Color.White, fontSize = 15.sp), cursorBrush = SolidColor(Accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { search() }),
                )
            }
            Text(
                if (query.isEmpty()) "Paste" else "✕", color = if (query.isEmpty()) Accent else Dim,
                fontSize = 14.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable { if (query.isEmpty()) paste() else field = TextFieldValue("") }
                    .semantics { contentDescription = if (query.isEmpty()) "Paste" else "Clear" }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            )
            Text(
                "Search", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(vertical = 6.dp).clip(RoundedCornerShape(19.dp)).background(Primary)
                    .clickable { search() }.padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
        // Only the ones that have been set; a result's menu sets them.
        val set = listOfNotNull(home?.let { Saving.HOME to it }, work?.let { Saving.WORK to it })
        if (set.isNotEmpty()) Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
            set.forEach { (kind, place) ->
                val isHome = kind == Saving.HOME
                SavedButton(
                    if (isHome) R.drawable.ic_home else R.drawable.ic_work, if (isHome) "Home" else "Work",
                    if (isHome) HomeColor else WorkColor, place, saving == kind, Modifier.weight(1f),
                    go = { go(place) },
                    change = { ask(kind) },
                    remove = {
                        keep(kind, null)
                        if (saving == kind) saving = Saving.NOTHING
                    },
                )
            }
        }
        if (favourites.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(favourites) { place -> FavouriteBadge(place, { pick(place) }, { favourite(place) }) }
        }
        val found = results
        val note = when {
            problem != null -> problem
            found != null && found.isEmpty() -> "Nothing found. Try adding the town."
            saving != Saving.NOTHING -> "Type the address, then tap it to save."
            found != null -> "Results"
            done != null -> done
            recent.isNotEmpty() -> "Recent"
            else -> "Search for a place. Its menu saves it as Home or Work."
        }
        if (searching || guessing) Row(Modifier.padding(start = 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Text("Searching", color = Accent, fontSize = 11.sp)
            Dots()
        } else Text(note.orEmpty(), color = Dim, fontSize = 11.sp, modifier = Modifier.padding(start = 4.dp))
        LazyColumn(Modifier.weight(1f).imePadding(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(found ?: recent) { place ->
                PlaceRow(
                    place, near?.let { units.distance(metersBetween(it.lat, it.lon, place.lat, place.lon)) },
                    near?.let { DriveStats.compass(bearing(it.lat, it.lon, place.lat, place.lon)) },
                    pick = { pick(place) },
                    starred = favourites.any { Places.same(it, place) },
                    star = { favourite(place) },
                    asHome = { keep(Saving.HOME, place) },
                    asWork = { keep(Saving.WORK, place) },
                    forget = if (place in recent) ({
                        places.forgetRecent(place)
                        changed++
                    }) else null,
                )
            }
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

/** Home or Work: tap to go there. Its menu changes or removes it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SavedButton(
    icon: Int, label: String, color: Color, place: Place, setting: Boolean, modifier: Modifier,
    go: () -> Unit, change: () -> Unit, remove: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier.fillMaxHeight().heightIn(min = 58.dp).clip(shape).background(color)
            .border(2.dp, if (setting) Color.White else color, shape)
            .combinedClickable(onClick = go, onLongClick = { menu = true })
            .padding(start = 12.dp),
        Arrangement.spacedBy(9.dp), Alignment.CenterVertically,
    ) {
        Icon(icon, Color.White, 20.dp)
        Column(Modifier.weight(1f).padding(vertical = 9.dp)) {
            Text(label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(place.name, color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box {
            More("Change or remove $label") { menu = true }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Change address") }, { menu = false; change() })
                DropdownMenuItem({ Text("Remove $label") }, { menu = false; remove() })
            }
        }
    }
}

@Composable
private fun PlaceRow(
    place: Place, away: String?, way: String?, pick: () -> Unit, starred: Boolean, star: () -> Unit,
    asHome: () -> Unit, asWork: () -> Unit, forget: (() -> Unit)?,
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().card(14.dp).clickable(onClick = pick).padding(start = 8.dp, top = 5.dp, bottom = 5.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        // How far and which way; a pin until the car's own position is known.
        Column(Modifier.width(62.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (away == null) Icon(R.drawable.ic_pin, Violet, 20.dp)
            else Text(away, color = Violet, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            if (way != null) Text(way, color = Dim, fontSize = 9.sp, lineHeight = 12.sp, maxLines = 1, softWrap = false)
        }
        Column(Modifier.weight(1f)) {
            Text(place.name, color = Color.White, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val address = Places.withoutCountry(place.detail, Locale.getDefault().country)
            if (address.isNotEmpty()) Text(address, color = Dim, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Box(
            Modifier.size(40.dp).clip(CircleShape).clickable(onClick = star)
                .semantics { contentDescription = if (starred) "Remove ${place.name} from favourites" else "Add ${place.name} to favourites" },
            Alignment.Center,
        ) { Icon(if (starred) R.drawable.ic_star else R.drawable.ic_star_outline, if (starred) Amber else Dim, 22.dp) }
        Box {
            More("More for ${place.name}") { menu = true }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Save as Home") }, { menu = false; asHome() })
                DropdownMenuItem({ Text("Save as Work") }, { menu = false; asWork() })
                if (forget != null) DropdownMenuItem({ Text("Remove from recent") }, { menu = false; forget() })
            }
        }
    }
}

/** A favourite: tap to go there, hold to remove it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FavouriteBadge(place: Place, go: () -> Unit, remove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.widthIn(max = 190.dp).card(22.dp).combinedClickable(onClick = go, onLongClick = { menu = true })
                .padding(start = 10.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
            Arrangement.spacedBy(7.dp), Alignment.CenterVertically,
        ) {
            Icon(R.drawable.ic_star, Amber, 16.dp)
            Column {
                Text(place.name, color = Color.White, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                // The street tells two branches of one shop apart.
                val street = place.detail.substringBefore(',').trim()
                if (street.isNotEmpty()) Text(street, color = Dim, fontSize = 10.sp, lineHeight = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem({ Text("Remove from favourites") }, { menu = false; remove() })
        }
    }
}

/** The three dots that open a menu. */
@Composable
private fun More(description: String, open: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(CircleShape).clickable(onClick = open).semantics { contentDescription = description },
        Alignment.Center,
    ) { Icon(R.drawable.ic_more, Color.White, 18.dp) }
}

/** Three dots lighting up in turn, to show that something is on its way. */
@Composable
private fun Dots() {
    val turn by rememberInfiniteTransition(label = "dots").animateFloat(
        0f, 3f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "turn",
    )
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        repeat(3) { i ->
            Box(Modifier.size(8.dp).clip(CircleShape).background(Accent.copy(alpha = if (turn.toInt() == i) 1f else .3f)))
        }
    }
}
