package com.example.simpleplayer.ui

import android.Manifest
import android.content.ContentUris
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaController
import com.example.simpleplayer.SimplePlayerApp
import com.example.simpleplayer.data.CachedFile
import com.example.simpleplayer.data.HiddenFile
import com.example.simpleplayer.data.PlaylistSong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FilesTab(controller: MediaController?) {
    val context = LocalContext.current
    val app = context.applicationContext as SimplePlayerApp
    val dao = app.database.playlistDao()
    val cachedDao = app.database.cachedFileDao()
    val scope = rememberCoroutineScope()

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                    Manifest.permission.READ_MEDIA_AUDIO
                else
                    Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasPermission = granted }

    LaunchedEffect(Unit) {
        if (!hasPermission) {
            permissionLauncher.launch(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                    Manifest.permission.READ_MEDIA_AUDIO
                else
                    Manifest.permission.READ_EXTERNAL_STORAGE
            )
        }
    }

    // --- LOGICA FOSSIFY: Carica i dati dal DB in modo reattivo ---
    // Se ha il permesso, osserva i file unici. Altrimenti lista vuota.
    val cachedFiles by produceState(initialValue = emptyList<CachedFile>(), hasPermission) {
        if (hasPermission) {
            // Questa raccolta è leggera e non blocca la UI
            cachedDao.observeUnique().collect { value = it }
        }
    }

    val hiddenIds by dao.observeHiddenIds().collectAsState(initial = null)
    val playlists by dao.observePlaylists().collectAsState(initial = emptyList())

    var selectedFile by remember { mutableStateOf<CachedFile?>(null) }
    var showPlaylistPicker by remember { mutableStateOf(false) }
    
    // Stato per mostrare un piccolo indicatore solo se stiamo aggiornando la cache in background
    var isUpdatingCache by remember { mutableStateOf(false) }

    // --- AGGIORNAMENTO CACHE IN BACKGROUND ---
    LaunchedEffect(hasPermission) {
        if (hasPermission) {
            // Controlliamo se la cache è vuota O se vogliamo forzare un refresh periodico
            val isEmpty = withContext(Dispatchers.IO) { cachedDao.count() == 0 }
            
            if (isEmpty) {
                isUpdatingCache = true
                withContext(Dispatchers.IO) {
                    try {
                        val fresh = queryAudioFiles(context)
                        cachedDao.replaceAll(fresh)
                    } catch (_: Exception) { }
                }
                isUpdatingCache = false
            } else {
                // Opzionale: Qui potresti mettere una logica leggera per controllare
                // solo i nuovi file senza riscansionare tutto. Per ora lasciamo stare
                // per mantenere la semplicità e la velocità.
            }
        }
    }

    if (!hasPermission) {
        Text("Serve il permesso per leggere i file audio", modifier = Modifier.padding(16.dp))
        return
    }

    // Mostra spinner SOLO se la cache è vuota e stiamo caricando la prima volta
    if (cachedFiles.isEmpty() && isUpdatingCache) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val hidden = hiddenIds ?: return
    val visibleFiles = cachedFiles.filter { it.mediaId !in hidden }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(visibleFiles, key = { it.mediaId }) { cached ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        onClick = {
                            val c = controller ?: return@combinedClickable
                            val items = visibleFiles.map { f ->
                                MediaItem.Builder()
                                    .setUri(f.uri)
                                    .setMediaId(f.mediaId.toString())
                                    .setMediaMetadata(
                                        MediaMetadata.Builder()
                                            .setTitle(f.title)
                                            .setArtist(f.artist)
                                            .build()
                                    )
                                    .build()
                            }
                            val index = visibleFiles.indexOf(cached).coerceAtLeast(0)
                            c.setMediaItems(items, index, 0L)
                            c.prepare()
                            c.play()
                        },
                        onLongClick = { selectedFile = cached }
                    )
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Text(cached.title)
                Text("${cached.artist} · ${formatTime(cached.durationMs)}", style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider()
        }
    }

    // ---------- Popup azioni ----------
    if (!showPlaylistPicker) {
        selectedFile?.let { file ->
            AlertDialog(
                onDismissRequest = { selectedFile = null },
                shape = RoundedCornerShape(8.dp),
                title = { Text(file.title) },
                text = {
                    Column {
                        TextButton(onClick = {
                            scope.launch { dao.hideFile(HiddenFile(file.mediaId)) }
                            selectedFile = null
                        }) { Text("Nascondi") }
                        TextButton(onClick = { showPlaylistPicker = true }) { Text("Aggiungi a playlist") }
                    }
                },
                confirmButton = {},
                dismissButton = { TextButton(onClick = { selectedFile = null }) { Text("Annulla") } }
            )
        }
    }

    // ---------- Popup scelta playlist ----------
    if (showPlaylistPicker) {
        val file = selectedFile
        AlertDialog(
            onDismissRequest = { showPlaylistPicker = false; selectedFile = null },
            shape = RoundedCornerShape(8.dp),
            title = { Text("Scegli playlist") },
            text = {
                Column(modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                    if (playlists.isEmpty()) {
                        Text("Nessuna playlist")
                    } else {
                        playlists.forEach { playlist ->
                            TextButton(
                                onClick = {
                                    if (file != null) {
                                        scope.launch {
                                            val song = PlaylistSong(
                                                playlistId = 0, mediaId = file.mediaId, title = file.title,
                                                artist = file.artist, uri = file.uri, path = null, position = 0
                                            )
                                            dao.addSongsToPlaylist(playlist.id, listOf(song))
                                        }
                                    }
                                    showPlaylistPicker = false; selectedFile = null
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(playlist.name, modifier = Modifier.fillMaxWidth()) }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showPlaylistPicker = false; selectedFile = null }) { Text("Annulla") } }
        )
    }
}

private fun formatTime(ms: Long): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val min = totalSec / 60
    val sec = totalSec % 60
    return "%d:%02d".format(min, sec)
}

private suspend fun queryAudioFiles(context: android.content.Context): List<CachedFile> {
    val list = mutableListOf<CachedFile>()
    val projection = arrayOf(
        MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE,
        MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.DURATION
    )
    val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} >= 5000"
    val cursor = context.contentResolver.query(
        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, projection, selection, null, "${MediaStore.Audio.Media.TITLE} ASC"
    )
    cursor?.use {
        val idCol = it.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
        val titleCol = it.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
        val artistCol = it.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
        val durCol = it.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
        while (it.moveToNext()) {
            val id = it.getLong(idCol)
            val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
            list.add(CachedFile(mediaId = id, title = it.getString(titleCol) ?: "Sconosciuto", artist = it.getString(artistCol) ?: "Sconosciuto", durationMs = it.getLong(durCol), uri = uri.toString()))
        }
    }
    return list
}
