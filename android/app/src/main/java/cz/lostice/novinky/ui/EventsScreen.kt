package cz.lostice.novinky.ui

import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.EventAvailable
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import cz.lostice.novinky.MainViewModel
import cz.lostice.novinky.data.Item
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

private enum class EventTimeFilter(val label: String) {
    UPCOMING("Nadcházející"),
    THIS_WEEK("Tento týden"),
    THIS_MONTH("Tento měsíc"),
    SINGLE_DAY("Jednodenní"),
    ALL("Vše")
}

private val CZECH_MONTHS = listOf(
    "Leden", "Únor", "Březen", "Duben", "Květen", "Červen",
    "Červenec", "Srpen", "Září", "Říjen", "Listopad", "Prosinec"
)

private fun Item.startLocalDate(): LocalDate? =
    runCatching { LocalDate.parse((date_start ?: date)?.take(10)) }.getOrNull()

private fun Item.endLocalDate(): LocalDate? =
    runCatching { LocalDate.parse((date_end ?: date_start ?: date)?.take(10)) }.getOrNull()

private fun formatDayHeader(d: LocalDate): String {
    val dow = when (d.dayOfWeek) {
        DayOfWeek.MONDAY -> "Pondělí"
        DayOfWeek.TUESDAY -> "Úterý"
        DayOfWeek.WEDNESDAY -> "Středa"
        DayOfWeek.THURSDAY -> "Čtvrtek"
        DayOfWeek.FRIDAY -> "Pátek"
        DayOfWeek.SATURDAY -> "Sobota"
        DayOfWeek.SUNDAY -> "Neděle"
        null -> ""
    }
    return "$dow ${d.dayOfMonth}. ${d.monthValue}. ${d.year}"
}

@Composable
fun EventsCalendarScreen(
    items: List<Item>?,
    loading: Boolean,
    vm: MainViewModel,
    unreadColors: UnreadColors,
    onClick: (Item) -> Unit
) {
    if (items == null) {
        Text(
            if (loading) "Načítání kalendáře akcí…" else "Žádné akce nebyly nalezeny.",
            modifier = Modifier.padding(24.dp)
        )
        return
    }

    val today = remember { LocalDate.now() }
    var monthOffset by rememberSaveable { mutableStateOf(0) }
    val shownMonth = remember(monthOffset) { YearMonth.from(today).plusMonths(monthOffset.toLong()) }
    var selectedDateIso by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedDate = remember(selectedDateIso) {
        selectedDateIso?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    }
    var calendarExpanded by rememberSaveable { mutableStateOf(true) }

    var query by rememberSaveable { mutableStateOf("") }
    var timeFilter by rememberSaveable { mutableStateOf(EventTimeFilter.UPCOMING) }
    var selectedCategory by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedVenue by rememberSaveable { mutableStateOf<String?>(null) }
    var showVenueMenu by remember { mutableStateOf(false) }

    val availableCategories = remember(items) {
        items.flatMap { it.categories }.distinct().sorted()
    }
    val availableVenues = remember(items) {
        items.mapNotNull { it.venue?.takeIf(String::isNotBlank) }.distinct().sorted()
    }

    val filteredByAttr = remember(items, query, selectedCategory, selectedVenue) {
        items.filter { it ->
            val matchQuery = query.isBlank() || listOfNotNull(
                it.title, it.text, it.venue, it.address, it.organizer, it.event_type
            ).any { field -> field.contains(query, ignoreCase = true) }

            val matchCat = selectedCategory == null || selectedCategory in it.categories
            val matchVenue = selectedVenue == null || it.venue == selectedVenue
            matchQuery && matchCat && matchVenue
        }
    }

    // Množina dnů v měsíci pro puntíky na kalendáři
    val startDays = remember(filteredByAttr) {
        filteredByAttr.mapNotNull { it.startLocalDate() }.toSet()
    }
    val multiDayItems = remember(filteredByAttr) {
        filteredByAttr.mapNotNull { it ->
            val s = it.startLocalDate() ?: return@mapNotNull null
            val e = it.endLocalDate() ?: s
            if (e.isAfter(s)) s to e else null
        }
    }

    // Výsledky pro seznam pod kalendářem
    val startingOnSelected = remember(filteredByAttr, selectedDate) {
        if (selectedDate == null) emptyList()
        else filteredByAttr.filter { it.startLocalDate() == selectedDate }
            .sortedWith(compareBy({ it.time_start ?: "" }, { it.title }))
    }

    val ongoingOnSelected = remember(filteredByAttr, selectedDate) {
        if (selectedDate == null) emptyList()
        else filteredByAttr.filter {
            val s = it.startLocalDate() ?: return@filter false
            val e = it.endLocalDate() ?: s
            s.isBefore(selectedDate) && !e.isBefore(selectedDate)
        }.sortedBy { it.endLocalDate() }
    }

    val ongoingNow = remember(filteredByAttr, selectedDate, timeFilter, today) {
        if (selectedDate != null || timeFilter == EventTimeFilter.SINGLE_DAY || timeFilter == EventTimeFilter.ALL) {
            emptyList()
        } else {
            filteredByAttr.filter {
                val s = it.startLocalDate() ?: return@filter false
                val e = it.endLocalDate() ?: s
                s.isBefore(today) && !e.isBefore(today) && ChronoUnit.DAYS.between(s, e) >= 2
            }.sortedBy { it.endLocalDate() }
        }
    }

    val groupedChronological = remember(filteredByAttr, selectedDate, timeFilter, shownMonth, today) {
        if (selectedDate != null) emptyMap()
        else {
            val ongoingIds = ongoingNow.map { it.id }.toSet()
            val list = filteredByAttr.filter { it ->
                if (it.id in ongoingIds) return@filter false
                val s = it.startLocalDate()
                val e = it.endLocalDate() ?: s
                when (timeFilter) {
                    EventTimeFilter.UPCOMING -> e == null || !e.isBefore(today)
                    EventTimeFilter.THIS_WEEK -> {
                        val weekEnd = today.plusDays(7)
                        s != null && e != null && !s.isAfter(weekEnd) && !e.isBefore(today)
                    }
                    EventTimeFilter.THIS_MONTH -> {
                        val mStart = shownMonth.atDay(1)
                        val mEnd = shownMonth.atEndOfMonth()
                        s != null && e != null && !s.isAfter(mEnd) && !e.isBefore(mStart)
                    }
                    EventTimeFilter.SINGLE_DAY -> {
                        s != null && e != null && ChronoUnit.DAYS.between(s, e) <= 1 && !e.isBefore(today)
                    }
                    EventTimeFilter.ALL -> true
                }
            }.sortedWith(compareBy({ it.startLocalDate() ?: LocalDate.MAX }, { it.time_start ?: "" }, { it.title }))

            list.groupBy { it.startLocalDate() }
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        // Interaktivní kalendář nahoře
        item(key = "calendar_widget") {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(2.dp)
            ) {
                Column(Modifier.padding(10.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { monthOffset-- }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Filled.ChevronLeft, contentDescription = "Předchozí měsíc")
                            }
                            Text(
                                "${CZECH_MONTHS[shownMonth.monthValue - 1]} ${shownMonth.year}",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 4.dp)
                            )
                            IconButton(onClick = { monthOffset++ }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Filled.ChevronRight, contentDescription = "Další měsíc")
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (monthOffset != 0 || selectedDate != null) {
                                TextButton(
                                    onClick = {
                                        monthOffset = 0
                                        selectedDateIso = null
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                ) {
                                    Text("Dnes", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            IconButton(
                                onClick = { calendarExpanded = !calendarExpanded },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    if (calendarExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                    contentDescription = if (calendarExpanded) "Sbalit kalendář" else "Rozbalit kalendář"
                                )
                            }
                        }
                    }

                    AnimatedVisibility(visible = calendarExpanded) {
                        Column {
                            Spacer(Modifier.height(4.dp))
                            Row(Modifier.fillMaxWidth()) {
                                listOf("Po", "Út", "St", "Čt", "Pá", "So", "Ne").forEach { dName ->
                                    Text(
                                        dName,
                                        modifier = Modifier.weight(1f),
                                        textAlign = TextAlign.Center,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.Gray,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            Spacer(Modifier.height(4.dp))

                            val firstDayOfMonth = shownMonth.atDay(1)
                            val leadingBlanks = firstDayOfMonth.dayOfWeek.value - 1
                            val totalDays = shownMonth.lengthOfMonth()
                            val cells = leadingBlanks + totalDays
                            val rows = (cells + 6) / 7

                            for (r in 0 until rows) {
                                Row(Modifier.fillMaxWidth()) {
                                    for (c in 0 until 7) {
                                        val cellIdx = r * 7 + c
                                        val dayNum = cellIdx - leadingBlanks + 1
                                        if (dayNum in 1..totalDays) {
                                            val day = shownMonth.atDay(dayNum)
                                            val isSelected = selectedDate == day
                                            val isToday = today == day
                                            val hasStart = day in startDays
                                            val hasOngoing = multiDayItems.any { (s, e) ->
                                                s.isBefore(day) && !e.isBefore(day)
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .aspectRatio(1.1f)
                                                    .padding(2.dp)
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(
                                                        when {
                                                            isSelected -> MaterialTheme.colorScheme.primary
                                                            hasStart -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                                            else -> Color.Transparent
                                                        }
                                                    )
                                                    .then(
                                                        if (isToday && !isSelected)
                                                            Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp))
                                                        else Modifier
                                                    )
                                                    .clickable {
                                                        selectedDateIso = if (isSelected) null else day.toString()
                                                    },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                    Text(
                                                        dayNum.toString(),
                                                        fontSize = 13.sp,
                                                        fontWeight = if (isSelected || isToday || hasStart) FontWeight.Bold else FontWeight.Normal,
                                                        color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                                                    )
                                                    Row(
                                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                                        modifier = Modifier.height(7.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        if (hasStart) {
                                                            Box(
                                                                Modifier
                                                                    .size(5.dp)
                                                                    .clip(CircleShape)
                                                                    .background(if (isSelected) MaterialTheme.colorScheme.onPrimary else Color(0xFFEAB308))
                                                            )
                                                        }
                                                        if (hasOngoing) {
                                                            Box(
                                                                Modifier
                                                                    .size(4.dp)
                                                                    .clip(CircleShape)
                                                                    .background(if (isSelected) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.75f) else MaterialTheme.colorScheme.secondary)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        } else {
                                            Spacer(Modifier.weight(1f))
                                        }
                                    }
                                }
                            }

                            // Legenda pod kalendářem
                            Row(
                                Modifier.fillMaxWidth().padding(top = 6.dp, start = 4.dp, end = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(7.dp).clip(CircleShape).background(Color(0xFFEAB308)))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Začátek / jednodenní akce", fontSize = 10.sp, color = Color.Gray)
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondary))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Probíhající výstava", fontSize = 10.sp, color = Color.Gray)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Vyhledávání a filtry
        item(key = "event_filters") {
            Column {
                SearchBar(
                    query = query,
                    onQueryChange = { query = it },
                    placeholder = "Hledat akci, místo nebo pořadatele…"
                )

                if (selectedDate != null) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = true,
                            onClick = { selectedDateIso = null },
                            label = { Text("📅 Vybraný den: ${selectedDate.dayOfMonth}. ${selectedDate.monthValue}. ${selectedDate.year}") },
                            trailingIcon = { Icon(Icons.Filled.Close, contentDescription = "Zrušit den", modifier = Modifier.size(16.dp)) }
                        )
                    }
                } else {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(EventTimeFilter.values()) { tf ->
                            FilterChip(
                                selected = timeFilter == tf,
                                onClick = { timeFilter = tf },
                                label = { Text(tf.label, fontSize = 12.sp) }
                            )
                        }
                    }
                }

                if (availableCategories.isNotEmpty() || availableVenues.size > 1) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (availableVenues.size > 1) {
                            item {
                                Box {
                                    FilterChip(
                                        selected = selectedVenue != null,
                                        onClick = { showVenueMenu = true },
                                        label = { Text(selectedVenue ?: "📍 Místo konání", fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        trailingIcon = { Icon(Icons.Filled.ExpandMore, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                    )
                                    DropdownMenu(expanded = showVenueMenu, onDismissRequest = { showVenueMenu = false }) {
                                        DropdownMenuItem(
                                            text = { Text("Všechna místa") },
                                            onClick = {
                                                selectedVenue = null
                                                showVenueMenu = false
                                            }
                                        )
                                        availableVenues.forEach { venue ->
                                            DropdownMenuItem(
                                                text = { Text(venue) },
                                                onClick = {
                                                    selectedVenue = venue
                                                    showVenueMenu = false
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        items(availableCategories) { catName ->
                            FilterChip(
                                selected = selectedCategory == catName,
                                onClick = {
                                    selectedCategory = if (selectedCategory == catName) null else catName
                                },
                                label = { Text(catName, fontSize = 12.sp) }
                            )
                        }
                    }
                }
            }
        }

        // Výsledky pro vybraný den na kalendáři
        if (selectedDate != null) {
            if (startingOnSelected.isEmpty() && ongoingOnSelected.isEmpty()) {
                item {
                    Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                        Text(
                            "Na den ${selectedDate.dayOfMonth}. ${selectedDate.monthValue}. ${selectedDate.year} nejsou naplánovány žádné akce.",
                            color = Color.Gray,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                if (startingOnSelected.isNotEmpty()) {
                    item {
                        EventSectionHeader("Akce dne ${formatDayHeader(selectedDate)}")
                    }
                    items(startingOnSelected, key = { "sel_${it.id}" }) { ev ->
                        EventCard(ev, vm, unreadColors, onClick)
                    }
                }
                if (ongoingOnSelected.isNotEmpty()) {
                    item {
                        EventSectionHeader("Probíhající výstavy a dlouhodobé akce")
                    }
                    items(ongoingOnSelected, key = { "ong_sel_${it.id}" }) { ev ->
                        EventCard(ev, vm, unreadColors, onClick)
                    }
                }
            }
        } else {
            // Obecný chronologický přehled
            if (ongoingNow.isNotEmpty()) {
                item {
                    EventSectionHeader("📌 Právě probíhá (dlouhodobé akce)")
                }
                items(ongoingNow, key = { "ong_${it.id}" }) { ev ->
                    EventCard(ev, vm, unreadColors, onClick)
                }
            }

            if (groupedChronological.isEmpty() && ongoingNow.isEmpty()) {
                item {
                    Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                        Text(
                            "Zadaným filtrům neodpovídá žádná akce.",
                            color = Color.Gray,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                groupedChronological.forEach { (dateKey, dayEvents) ->
                    item(key = "hdr_${dateKey ?: "nodate"}") {
                        EventSectionHeader(dateKey?.let { formatDayHeader(it) } ?: "Ostatní termíny")
                    }
                    items(dayEvents, key = { "ev_${it.id}" }) { ev ->
                        EventCard(ev, vm, unreadColors, onClick)
                    }
                }
            }
        }
    }
}

@Composable
private fun EventSectionHeader(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.ExtraBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 2.dp)
    )
}

@Composable
private fun EventCard(
    item: Item,
    vm: MainViewModel,
    unreadColors: UnreadColors,
    onClick: (Item) -> Unit
) {
    val isUnread = !vm.isItemRead(item.id)
    val cardBg = if (isUnread) unreadColors.cardBackground else MaterialTheme.colorScheme.surface
    val cardModifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp)
        .clickable {
            vm.markAsRead(item.id)
            onClick(item)
        }
        .then(
            if (isUnread) Modifier.border(1.5.dp, unreadColors.cardBorder, RoundedCornerShape(12.dp))
            else Modifier
        )

    Card(
        modifier = cardModifier,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = cardBg),
        elevation = CardDefaults.cardElevation(if (isUnread) 3.dp else 1.dp)
    ) {
        Row(
            Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val imgUrl = item.thumb?.takeIf(String::isNotBlank) ?: item.images.firstOrNull()
            if (imgUrl != null) {
                AsyncImage(
                    model = imgUrl,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(84.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f))
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(84.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.Event,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(34.dp)
                    )
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (isUnread) {
                        Surface(color = unreadColors.tagBackground, shape = RoundedCornerShape(4.dp)) {
                            Text(
                                "NOVÉ",
                                color = unreadColors.tagText,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                    Text(
                        item.date_text?.ifBlank { null } ?: item.displayDate,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(Modifier.height(3.dp))
                Text(
                    item.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                if (!item.venue.isNullOrBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.LocationOn,
                            contentDescription = null,
                            tint = Color.Gray,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(
                            item.venue,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.Gray,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (!item.price.isNullOrBlank() || item.categories.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        item.categories.firstOrNull()?.let { catLabel ->
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text(
                                    catLabel,
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                        if (!item.price.isNullOrBlank()) {
                            Text(
                                item.price,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Kompletní detail události z Kalendáře akcí včetně metadat, kalendáře a zvýrazněných odstavců. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EventDetailContent(
    item: Item,
    fontScale: Float,
    activeBodyParagraph: Int,
    listState: LazyListState = rememberLazyListState(),
    onOpenPdf: (url: String, title: String, page: Int) -> Unit
) {
    val context = LocalContext.current
    val (bodyParagraphs, footerText) = remember(item.text) { splitBodyAndFooter(item.text) }

    LaunchedEffect(activeBodyParagraph) {
        if (activeBodyParagraph >= 0) {
            val headerCount = 2 // obrázky + karta metadat
            listState.animateScrollToItem(headerCount + activeBodyParagraph)
        }
    }

    SelectionContainer {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            // Obrázky (plná šířka nebo galerie)
            item(key = "ev_images") {
                val imgs = item.images.ifEmpty { listOfNotNull(item.thumb?.takeIf(String::isNotBlank)) }
                if (imgs.size == 1) {
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        elevation = CardDefaults.cardElevation(2.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                            .clickable {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(imgs[0])))
                            }
                    ) {
                        AsyncImage(
                            model = imgs[0],
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                } else if (imgs.size > 1) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(imgs) { imgUrl ->
                            Card(
                                shape = RoundedCornerShape(10.dp),
                                elevation = CardDefaults.cardElevation(2.dp),
                                modifier = Modifier
                                    .height(200.dp)
                                    .width(280.dp)
                                    .clickable {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(imgUrl)))
                                    }
                            ) {
                                AsyncImage(
                                    model = imgUrl,
                                    contentDescription = item.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }
                }
            }

            // Strukturovaná karta všech údajů z webu
            item(key = "ev_meta") {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(2.dp),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!item.date_text.isNullOrBlank()) {
                            EventMetaRow(Icons.Filled.CalendarMonth, "Kdy", item.date_text)
                        }
                        if (!item.duration.isNullOrBlank()) {
                            EventMetaRow(Icons.Filled.Schedule, "Časové informace", item.duration)
                        }
                        if (!item.venue.isNullOrBlank()) {
                            EventMetaRow(Icons.Filled.LocationOn, "Místo konání", item.venue)
                        }
                        if (!item.address.isNullOrBlank()) {
                            EventMetaRow(
                                icon = Icons.Filled.LocationOn,
                                label = "Adresa místa konání",
                                value = item.address,
                                onClick = {
                                    val geo = Uri.parse("geo:0,0?q=${Uri.encode(item.address)}")
                                    context.startActivity(Intent(Intent.ACTION_VIEW, geo))
                                }
                            )
                        }
                        if (!item.event_type.isNullOrBlank()) {
                            EventMetaRow(Icons.Filled.Tag, "Typ akce", item.event_type)
                        }
                        if (!item.price.isNullOrBlank()) {
                            EventMetaRow(Icons.Filled.ConfirmationNumber, "Vstupné / cena", item.price)
                        }
                        if (!item.organizer.isNullOrBlank()) {
                            EventMetaRow(Icons.Filled.Person, "Organizátor", item.organizer)
                        }
                        item.extra_info.forEach { ex ->
                            if (ex.value.isNotBlank()) {
                                EventMetaRow(Icons.Filled.Event, ex.label, ex.value)
                            }
                        }
                        if (item.flags.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                item.flags.forEach { fl ->
                                    Surface(
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            fl,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                            }
                        }

                        HorizontalDivider(Modifier.padding(vertical = 2.dp))

                        OutlinedButton(
                            onClick = { openAddToCalendarIntent(context, item) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Filled.EventAvailable, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Přidat do kalendáře v telefonu")
                        }
                    }
                }
            }

            // Zvýrazněné odstavce textu
            itemsIndexed(bodyParagraphs) { idx, para ->
                ParagraphCard(
                    text = para,
                    fontScale = fontScale,
                    isSpeaking = activeBodyParagraph == idx
                )
            }

            // Přílohy a soubory
            if (item.files.isNotEmpty()) {
                item(key = "ev_files") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f))
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.AttachFile, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "Přílohy a soubory (${item.files.size}):",
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            item.files.forEach { file ->
                                val isPdf = file.url.contains(".pdf", ignoreCase = true) ||
                                    file.name.contains(".pdf", ignoreCase = true) ||
                                    file.url.contains("evt_file.php")
                                Button(
                                    onClick = {
                                        if (isPdf) onOpenPdf(file.url, file.name, 1)
                                        else context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(file.url)))
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.surface,
                                        contentColor = MaterialTheme.colorScheme.primary
                                    ),
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                                ) {
                                    Icon(
                                        if (isPdf) Icons.Filled.PictureAsPdf else Icons.Filled.AttachFile,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        file.name,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Patička (Datum vložení / aktualizace)
            if (!footerText.isNullOrBlank()) {
                item(key = "ev_footer") {
                    Text(
                        footerText,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.Gray,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun EventMetaRow(
    icon: ImageVector,
    label: String,
    value: String,
    onClick: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp).padding(top = 2.dp)
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = Color.Gray)
            Text(
                value,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (onClick != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

private fun openAddToCalendarIntent(context: android.content.Context, item: Item) {
    val startDate = item.startLocalDate() ?: return
    val endDate = item.endLocalDate() ?: startDate
    val startTime = item.time_start?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
    val endTime = item.time_end?.let { runCatching { LocalTime.parse(it) }.getOrNull() }

    val startMillis = LocalDateTime.of(startDate, startTime ?: LocalTime.of(9, 0))
        .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val endMillis = LocalDateTime.of(endDate, endTime ?: LocalTime.of(17, 0))
        .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    val intent = Intent(Intent.ACTION_INSERT).apply {
        data = CalendarContract.Events.CONTENT_URI
        putExtra(CalendarContract.Events.TITLE, item.title)
        putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMillis)
        putExtra(CalendarContract.EXTRA_EVENT_END_TIME, maxOf(startMillis + 3600_000L, endMillis))
        if (startTime == null && endTime == null) {
            putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, true)
        }
        val loc = item.address?.ifBlank { null } ?: item.venue
        if (!loc.isNullOrBlank()) {
            putExtra(CalendarContract.Events.EVENT_LOCATION, loc)
        }
        putExtra(CalendarContract.Events.DESCRIPTION, item.text)
    }
    runCatching { context.startActivity(intent) }
}

/** Rozdělí text příspěvku na tělo (reálné odstavce) a metadata patičku (Datum vložení/aktualizace). */
fun splitBodyAndFooter(text: String): Pair<List<String>, String?> {
    val clean = text.trim()
    if (clean.isBlank()) {
        return listOf("Text se nepodařilo z dokumentu získat. Otevřete původní odkaz.") to null
    }
    val idx = clean.indexOf("\n\nDatum vložení:")
    val (bodyStr, footerStr) = if (idx >= 0) {
        clean.substring(0, idx).trim() to clean.substring(idx + 2).trim()
    } else if (clean.startsWith("Datum vložení:")) {
        "" to clean
    } else {
        clean to null
    }
    val paras = bodyStr.split(Regex("\\n{2,}")).map { it.trim() }.filter { it.isNotEmpty() }
    return paras to footerStr
}

/** Zvýrazněná karta odstavce pro pohodlné čtení a zvýraznění aktivně předčítaného odstavce. */
@Composable
fun ParagraphCard(
    text: String,
    fontScale: Float,
    isSpeaking: Boolean
) {
    val bg = if (isSpeaking) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
    val borderColor = if (isSpeaking) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.22f)
    val accentBarColor = if (isSpeaking) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary.copy(alpha = 0.65f)

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = bg,
        tonalElevation = if (isSpeaking) 3.dp else 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(if (isSpeaking) 2.dp else 1.dp, borderColor, RoundedCornerShape(10.dp))
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 12.dp, top = 11.dp, bottom = 11.dp)) {
            Box(
                modifier = Modifier
                    .width(3.5.dp)
                    .height(22.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(accentBarColor)
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                if (isSpeaking) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(bottom = 4.dp)
                    ) {
                        Icon(
                            Icons.Filled.VolumeUp,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "Právě čteno",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Text(
                    text = text,
                    fontSize = (16.5f * fontScale).sp,
                    lineHeight = (16.5f * fontScale * 1.55f).sp,
                    color = if (isSpeaking) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}
