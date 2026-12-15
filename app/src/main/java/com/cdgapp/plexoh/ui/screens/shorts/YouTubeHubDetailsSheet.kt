package com.cdgapp.plexoh.ui.screens.shorts

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.cdgapp.plexoh.data.engines.newpipe.ShortPlaybackSources
import com.cdgapp.plexoh.data.engines.newpipe.ShortVideoItem
import com.cdgapp.plexoh.data.engines.newpipe.YouTubeCommentItem
import com.cdgapp.plexoh.data.engines.newpipe.YouTubeCommentsPage
import com.cdgapp.plexoh.ui.theme.PlexohColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YouTubeHubDetailsSheet(
    item: ShortVideoItem,
    sources: ShortPlaybackSources?,
    commentsPage: YouTubeCommentsPage?,
    isLoadingComments: Boolean,
    commentsError: String?,
    isFollowingChannel: Boolean,
    initialTabIndex: Int = 2,
    onDismiss: () -> Unit,
    onRetryComments: () -> Unit,
    onToggleFollow: () -> Unit,
    onSeekToChapter: (Long) -> Unit,
    onOpenExternal: (String) -> Unit
) {
    val chapters = sources?.chapters.orEmpty()
    var selectedTab by remember(item.sourceUrl, initialTabIndex) {
        mutableIntStateOf(
            when {
                initialTabIndex == 0 && chapters.isEmpty() -> 1
                else -> initialTabIndex.coerceIn(0, 2)
            }
        )
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = PlexohColors.SurfaceCard,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 340.dp, max = 560.dp)
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = item.author,
                        style = MaterialTheme.typography.bodySmall,
                        color = PlexohColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                FilledTonalButton(
                    onClick = onToggleFollow,
                    enabled = sources?.uploaderUrl != null,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = if (isFollowingChannel) {
                            PlexohColors.ElectricCyan
                        } else {
                            PlexohColors.SurfaceElevated
                        },
                        contentColor = if (isFollowingChannel) {
                            PlexohColors.OnCyan
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                ) {
                    Icon(
                        imageVector = if (isFollowingChannel) Icons.Rounded.Check else Icons.Rounded.PersonAdd,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(if (isFollowingChannel) "Siguiendo" else "Seguir")
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "Cerrar",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            val chapterLabel = if (chapters.isNotEmpty()) "Capítulos (${chapters.size})" else "Capítulos"
            val commentCount = commentsPage?.totalCount?.takeIf { it > 0 }
            val commentsLabel = if (commentCount != null) {
                "Comentarios (${formatCompactCount(commentCount.toLong())})"
            } else {
                "Comentarios"
            }

            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = Color.Transparent,
                contentColor = PlexohColors.ElectricCyan
            ) {
                listOf(chapterLabel, "Descripción", commentsLabel).forEachIndexed { idx, title ->
                    Tab(
                        selected = selectedTab == idx,
                        onClick = { selectedTab = idx },
                        text = {
                            Text(
                                text = title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (selectedTab == idx) PlexohColors.ElectricCyan else PlexohColors.TextSecondary
                            )
                        }
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            when (selectedTab) {
                0 -> {
                    if (chapters.isEmpty()) {
                        Box(
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (sources == null) "Cargando capítulos..." else "Este video no incluye capítulos",
                                color = PlexohColors.TextSecondary
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(bottom = 16.dp)
                        ) {
                            items(chapters) { chapter ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = PlexohColors.SurfaceElevated,
                                    border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            onSeekToChapter(chapter.startSeconds * 1000L)
                                            onDismiss()
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Surface(
                                            color = PlexohColors.ElectricCyan.copy(alpha = 0.18f),
                                            shape = RoundedCornerShape(8.dp)
                                        ) {
                                            Text(
                                                text = formatChapterTime(chapter.startSeconds),
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                style = MaterialTheme.typography.labelMedium,
                                                color = PlexohColors.ElectricCyan,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                        Text(
                                            text = chapter.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Icon(
                                            Icons.Rounded.PlayArrow,
                                            contentDescription = "Ir al capítulo",
                                            tint = PlexohColors.ElectricCyan
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                1 -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        val views = sources?.viewCount ?: item.viewCount
                        val likes = sources?.likeCount
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            views?.let {
                                StatBadge(icon = Icons.Rounded.Visibility, text = "${formatCompactCount(it)} vistas")
                            }
                            likes?.let {
                                StatBadge(icon = Icons.Rounded.ThumbUp, text = formatCompactCount(it))
                            }
                            item.uploadDate?.let {
                                StatBadge(icon = Icons.Rounded.Schedule, text = it)
                            }
                        }

                        SelectionContainer {
                            Text(
                                text = sources?.description?.takeIf { it.isNotBlank() }
                                    ?: if (sources == null) "Cargando descripción..." else "Sin descripción disponible",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f)
                            )
                        }

                        OutlinedButton(
                            onClick = { onOpenExternal(item.sourceUrl) },
                            border = BorderStroke(1.dp, PlexohColors.BorderSubtle),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, tint = PlexohColors.ElectricCyan)
                            Spacer(Modifier.width(8.dp))
                            Text("Abrir en YouTube", color = MaterialTheme.colorScheme.onSurface)
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                }

                else -> {
                    when {
                        isLoadingComments -> {
                            Box(
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(color = PlexohColors.ElectricCyan)
                            }
                        }

                        commentsError != null -> {
                            Column(
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text(commentsError, color = PlexohColors.TextSecondary)
                                Spacer(Modifier.height(10.dp))
                                Button(
                                    onClick = onRetryComments,
                                    colors = ButtonDefaults.buttonColors(containerColor = PlexohColors.ElectricCyan)
                                ) {
                                    Text("Reintentar", color = PlexohColors.OnCyan)
                                }
                            }
                        }

                        commentsPage?.commentsDisabled == true -> {
                            Box(
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("Los comentarios están desactivados en este video", color = PlexohColors.TextSecondary)
                            }
                        }

                        commentsPage?.items.isNullOrEmpty() -> {
                            Box(
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("No hay comentarios para mostrar", color = PlexohColors.TextSecondary)
                            }
                        }

                        else -> {
                            LazyColumn(
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                contentPadding = PaddingValues(bottom = 16.dp)
                            ) {
                                items(commentsPage?.items.orEmpty(), key = YouTubeCommentItem::id) { comment ->
                                    CommentCard(comment)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatBadge(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = PlexohColors.SurfaceElevated
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(icon, contentDescription = null, tint = PlexohColors.ElectricCyan, modifier = Modifier.size(15.dp))
            Text(
                text,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun CommentCard(comment: YouTubeCommentItem) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = PlexohColors.SurfaceElevated,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top
        ) {
            if (!comment.avatarUrl.isNullOrBlank()) {
                AsyncImage(
                    model = comment.avatarUrl,
                    contentDescription = comment.author,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(34.dp).clip(CircleShape)
                )
            } else {
                Surface(
                    shape = CircleShape,
                    color = PlexohColors.ElectricCyan.copy(alpha = 0.2f),
                    modifier = Modifier.size(34.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            comment.author.take(1).uppercase(),
                            color = PlexohColors.ElectricCyan,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        comment.author,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (comment.isPinned) {
                        Icon(Icons.Rounded.PushPin, contentDescription = "Fijado", tint = PlexohColors.ElectricCyan, modifier = Modifier.size(14.dp))
                    }
                    if (comment.isHearted) {
                        Icon(Icons.Rounded.Favorite, contentDescription = "Corazón del creador", tint = Color(0xFFFF5A79), modifier = Modifier.size(14.dp))
                    }
                    comment.uploadDate?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = PlexohColors.TextSecondary)
                    }
                }
                Text(
                    comment.text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f)
                )
                comment.likeCountText?.let { likes ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Rounded.ThumbUp, contentDescription = null, tint = PlexohColors.TextSecondary, modifier = Modifier.size(13.dp))
                        Text(likes, style = MaterialTheme.typography.labelSmall, color = PlexohColors.TextSecondary)
                    }
                }
            }
        }
    }
}

private fun formatChapterTime(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    val hrs = safe / 3600
    val mins = (safe % 3600) / 60
    val secs = safe % 60
    return if (hrs > 0) "%d:%02d:%02d".format(hrs, mins, secs) else "%d:%02d".format(mins, secs)
}

private fun formatCompactCount(count: Long): String = when {
    count >= 1_000_000 -> "%.1f M".format(count / 1_000_000.0)
    count >= 1_000 -> "%.1f mil".format(count / 1_000.0)
    else -> count.toString()
}
