@file:OptIn(ExperimentalFoundationApi::class)

package com.example.simpleplayer.ui

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import com.example.simpleplayer.data.Playlist
import com.example.simpleplayer.data.PlaylistSong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

@Composable
fun PlaylistTab(controller: MediaController?) {

    val context = LocalContext.current
    val app = context.applicationContext as SimplePlayerApp
    val dao = app.database.playlistDao()
    val cachedDao = app.database.cachedFileDao()
    val scope = rememberCoroutineScope()

    val playlists by dao.observePlaylists().collectAsState(initial = emptyList())
    val hiddenIds by dao.observeHiddenIds().collectAsState(initial = emptyList())
    val cachedFiles by cachedDao.observeAll().collectAsState(initial = emptyList())

    var showNameDialog by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var renamingPlaylist by remember { mutableStateOf<Playlist?>(null) }

    var showFileDialog by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(setOf<Long>()) }
    var addingToPlaylist by remember { mutableStateOf<Playlist?>(null) }
    var mode by remember { mutableStateOf("") }

    var openedPlaylist by remember { mutableStateOf<Playlist?>(null) }
    var openedSongs by remember { mutableStateOf<List<PlaylistSong>>(emptyList()) }

    var actionsPlaylist by remember { mutableStateOf<Playlist?>(null) }
    var deleteConfirmPlaylist by remember { mutableStateOf<Playlist?>(null) }

    var deletingMode by remember { mutableStateOf(false) }
    var orderingMode by remember { mutableStateOf(false) }

    var localSongs by remember { mutableStateOf<List<PlaylistSong>>(emptyList()) }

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
    ) { granted ->
        hasPermission = granted
        if (granted && mode.isNotEmpty()) {
            showFileDialog = true
        }
    }

    LaunchedEffect(hasPermission) {
        if (hasPermission) {
            withContext(Dispatchers.IO) {
                try {
                    val fresh = queryAudioFiles(context)
                    cachedDao.replaceAll(fresh)
                } catch (_: Exception) { }
            }
        }
    }

    LaunchedEffect(openedPlaylist) {
        val pl = openedPlaylist
        if (pl != null) {
            dao.observeSongs(pl.id).collect { openedSongs = it }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {

            LazyColumn(modifier = Modifier.weight(1f)) {
                items(playlists, key = { it.id }) { playlist ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { actionsPlaylist = playlist }
                            .padding(horizontal = 16.dp, vertical = 20.dp)
                    ) {
                        Text(playlist.name)
                    }
                    HorizontalDivider()
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.End
            ) {
                Button(
                    onClick = {
                        newName = ""
                        renamingPlaylist = null
                        addingToPlaylist = null
                        mode = ""
                        showNameDialog = true
                    }
                ) {
                    Text("Aggiungi playlist")
                }
            }
        }
    }

    // ---------- Popup azioni playlist ----------
    actionsPlaylist?.let { playlist ->
        AlertDialog(
            onDismissRequest = { actionsPlaylist = null },
            shape = RoundedCornerShape(8.dp),
            title = { Text(playlist.name) },
            text = {
                Column {
                    TextButton(onClick = {
                        actionsPlaylist = null
                        val c = controller ?: return@TextButton
                        scope.launch {
                            val songs = dao.getSongs(playlist.id)
                            if (songs.isNotEmpty()) {
                                val items = songs.map { s ->
                                    MediaItem.Builder()
                                        .setUri(s.uri)
                                        .setMediaId(s.mediaId.toString())
                                        .setMediaMetadata(
                                            MediaMetadata.Builder()
                                                .setTitle(s.title)
                                                .setArtist(s.artist)
                                                .build()
                                        )
                                        .build()
                                }
                                c.setMediaItems(items, 0, 0L)
                                c.prepare()
                                c.play()
                            }
                        }
                    }) { Text("Riproduci") }

                    TextButton(onClick = {
                        actionsPlaylist = null
                        selectedIds = emptySet()
                        addingToPlaylist = playlist
                        mode = "add"
                        if (hasPermission) {
                            showFileDialog = true
                        } else {
                            permissionLauncher.launch(
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                                    Manifest.permission.READ_MEDIA_AUDIO
                                else
                                    Manifest.permission.READ_EXTERNAL_STORAGE
                            )
                        }
                    }) { Text("Aggiungi brani") }

                    TextButton(onClick = {
                        actionsPlaylist = null
                        scope.launch {
                            localSongs = dao.getSongs(playlist.id)
                            openedPlaylist = playlist
                            orderingMode = true
                        }
                    }) { Text("Ordina brani") }

                    TextButton(onClick = {
                        actionsPlaylist = null
                        openedPlaylist = playlist
                        deletingMode = true
                    }) { Text("Elimina brani") }

                    TextButton(onClick = {
                        actionsPlaylist = null
                        newName = playlist.name
                        renamingPlaylist = playlist
                        showNameDialog = true
                    }) { Text("Rinomina") }

                    TextButton(onClick = {
                        actionsPlaylist = null
                        deleteConfirmPlaylist = playlist
                    }) { Text("Elimina") }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { actionsPlaylist = null }) { Text("Chiudi") }
            }
        )
    }

    // ---------- Popup conferma eliminazione playlist ----------
    deleteConfirmPlaylist?.let { playlist ->
        AlertDialog(
            onDismissRequest = { deleteConfirmPlaylist = null },
            shape = RoundedCornerShape(8.dp),
            title = { Text("Eliminare la playlist?") },
            text = { Text("\"${playlist.name}\" verrà eliminata definitivamente.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { dao.deletePlaylist(playlist.id) }
                    deleteConfirmPlaylist = null
                }) { Text("Elimina") }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmPlaylist = null }) { Text("Annulla") }
            }
        )
    }

    // ---------- Popup brani della playlist ----------
    openedPlaylist?.let { playlist ->
        if (orderingMode) {
            val lazyListState = rememberLazyListState()
            val reorderableState = rememberReorderableLazyListState(lazyListState) { from, to ->
                localSongs = localSongs.toMutableList().apply {
                    add(to.index, removeAt(from.index))
                }
            }

            AlertDialog(
                onDismissRequest = {
                    scope.launch {
                        dao.reorderSongs(playlist.id, localSongs.map { it.id })
                    }
                    openedPlaylist = null
                    orderingMode = false
                },
                shape = RoundedCornerShape(8.dp),
                title = { Text("Ordina: ${playlist.name}") },
                text = {
                    LazyColumn(
                        state = lazyListState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 300.dp)
                    ) {
                        items(localSongs, key = { it.id }) { song ->
                            ReorderableItem(reorderableState, key = song.id) { _ ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Filled.DragHandle,
                                        contentDescription = "Trascina",
                                        modifier = Modifier
                                            .draggableHandle(onDragStopped = {})
                                            .padding(end = 8.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(song.title, maxLines = 1)
                                        Text(
                                            song.artist,
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        scope.launch {
                            dao.reorderSongs(playlist.id, localSongs.map { it.id })
                        }
                        openedPlaylist = null
                        orderingMode = false
                    }) { Text("Salva") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        openedPlaylist = null
                        orderingMode = false
                    }) { Text("Annulla") }
                }
            )
        } else {
            AlertDialog(
                onDismissRequest = {
                    openedPlaylist = null
                    deletingMode = false
                },
                shape = RoundedCornerShape(8.dp),
                title = { Text(playlist.name) },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 300.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        if (openedSongs.isEmpty()) {
                            Text("Nessun brano")
                        } else {
                            openedSongs.forEach { song ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable {
                                                if (!deletingMode) {
                                                    val c = controller ?: return@clickable
                                                    val index = openedSongs.indexOf(song)
                                                    val items = openedSongs.map { s ->
                                                        MediaItem.Builder()
                                                            .setUri(s.uri)
                                                            .setMediaId(s.mediaId.toString())
                                                            .setMediaMetadata(
                                                                MediaMetadata.Builder()
                                                                    .setTitle(s.title)
                                                                    .setArtist(s.artist)
                                                                    .build()
                                                            )
                                                            .build()
                                                    }
                                                    c.setMediaItems(items, index, 0L)
                                                    c.prepare()
                                                    c.play()
                                                }
                                            }
                                    ) {
                                        Text(song.title, maxLines = 1)
                                        Text(
                                            song.artist,
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1
                                        )
                                    }
                                    if (deletingMode) {
                                        IconButton(onClick = {
                                            scope.launch {
                                                dao.removeSong(playlist.id, song.mediaId)
                                            }
                                        }) {
                                            Icon(Icons.Filled.Close, contentDescription = "Rimuovi")
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = {
                        openedPlaylist = null
                        deletingMode = false
                    }) { Text("Chiudi") }
                }
            )
        }
    }

    // ---------- Popup nome ----------
    if (showNameDialog) {
        AlertDialog(
            onDismissRequest = { showNameDialog = false },
            shape = RoundedCornerShape(8.dp),
            title = { Text(if (renamingPlaylist == null) "Nuova playlist" else "Rinomina") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("Nome") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showNameDialog = false
                    if (newName.isNotBlank()) {
                        val renaming = renamingPlaylist
                        if (renaming != null) {
                            scope.launch { dao.renamePlaylist(renaming.id, newName) }
                        } else {
                            selectedIds = emptySet()
                            addingToPlaylist = null
                            mode = "create"
                            if (hasPermission) {
                                showFileDialog = true
                            } else {
                                permissionLauncher.launch(
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                                        Manifest.permission.READ_MEDIA_AUDIO
                                    else
                                        Manifest.permission.READ_EXTERNAL_STORAGE
                                )
                            }
                        }
                    }
                }) { Text("OK") }
            },
            dismissButton = {
                TextButton(onClick = { showNameDialog = false }) { Text("Annulla") }
            }
        )
    }

    // ---------- Popup selezione file ----------
    if (showFileDialog) {
        val visibleFiles = cachedFiles.filter { it.mediaId !in hiddenIds }

        AlertDialog(
            onDismissRequest = {
                showFileDialog = false
                addingToPlaylist = null
                mode = ""
            },
            shape = RoundedCornerShape(8.dp),
            title = {
                Text(
                    if (mode == "add") "Aggiungi a ${addingToPlaylist?.name}"
                    else "Scegli i brani"
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    if (visibleFiles.isEmpty()) {
                        Text("Nessun file disponibile")
                    } else {
                        visibleFiles.forEach { file ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(file.title, maxLines = 1)
                                    Text(
                                        file.artist,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1
                                    )
                                }
                                Checkbox(
                                    checked = file.mediaId in selectedIds,
                                    onCheckedChange = { checked ->
                                        selectedIds =
                                            if (checked) selectedIds + file.mediaId
                                            else selectedIds - file.mediaId
                                    }
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val chosen = cachedFiles
                        .filter { it.mediaId in selectedIds }
                        .map { f ->
                            PlaylistSong(
                                playlistId = 0,
                                mediaId = f.mediaId,
                                title = f.title,
                                artist = f.artist,
                                uri = f.uri,
                                path = null,
                                position = 0
                            )
                        }

                    val currentMode = mode
                    val adding = addingToPlaylist

                    scope.launch {
                        if (currentMode == "add" && adding != null) {
                            dao.addSongsToPlaylist(adding.id, chosen)
                        } else {
                            dao.createPlaylistWithSongs(newName, chosen)
                        }
                    }

                    showFileDialog = false
                    addingToPlaylist = null
                    mode = ""
                }) { Text("Fatto") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showFileDialog = false
                    addingToPlaylist = null
                    mode = ""
                }) { Text("Annulla") }
            }
        )
    }
}

private suspend fun queryAudioFiles(context: Context): List<CachedFile> {
    val list = mutableListOf<CachedFile>()
    val projection = arrayOf(
        MediaStore.Audio.Media._ID,
        MediaStore.Audio.Media.TITLE,
        MediaStore.Audio.Media.ARTIST,
        MediaStore.Audio.Media.DURATION
    )
    val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 " +
            "AND ${MediaStore.Audio.Media.DURATION} >= 5000"
    val cursor = context.contentResolver.query(
        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
        projection,
        selection,
        null,
        "${MediaStore.Audio.Media.TITLE} ASC"
    )

    cursor?.use {
        val idCol = it.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
        val titleCol = it.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
        val artistCol = it.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
        val durCol = it.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)

        while (it.moveToNext()) {
            val id = it.getLong(idCol)
            val uri = ContentUris.withAppendedId(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id
            )
            list.add(
                CachedFile(
                    mediaId = id,
                    title = it.getString(titleCol) ?: "Sconosciuto",
                    artist = it.getString(artistCol) ?: "Sconosciuto",
                    durationMs = it.getLong(durCol),
                    uri = uri.toString()
                )
            )
        }
    }
    return list
}
