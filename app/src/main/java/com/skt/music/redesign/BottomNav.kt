package com.skt.music.redesign

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class NavItem(val route: String, val label: String, val icon: ImageVector)

/** Classic Looper bottom nav: 3 tabs, selected icon in a white rounded square. */
@Composable
fun BottomNav(selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    val motion = LocalMotion.current
    val items = listOf(
        NavItem("home", "Home", Icons.Rounded.Home),
        NavItem("songs", "Songs", Icons.Rounded.MusicNote),
        NavItem("library", "Library", Icons.Rounded.LibraryMusic)
    )
    Row(modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
        items.forEach { item ->
            val sel = item.route == selected
            val bgScale by animateFloatAsState(
                targetValue = if (sel) 1f else 0.8f,
                animationSpec = if (motion.reduce) snap()
                    else spring(dampingRatio = 0.65f, stiffness = 500f),
                label = "navSelScale"
            )
            Column(
                Modifier.width(72.dp).bounceClick { onSelect(item.route) },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(Modifier.width(38.dp).height(34.dp), contentAlignment = Alignment.Center) {
                    if (sel) {
                        Box(
                            Modifier.matchParentSize()
                                .graphicsLayer { scaleX = bgScale; scaleY = bgScale }
                                .clip(RoundedCornerShape(9.dp))
                                .background(Color.White)
                        )
                    }
                    Icon(
                        item.icon,
                        item.label,
                        tint = if (sel) Color.Black else Color.White.copy(alpha = 0.55f),
                        modifier = Modifier.size(24.dp)
                    )
                }
                Text(item.label, color = if (sel) Color.White else Color.White.copy(alpha = 0.55f), fontSize = 14.sp)
            }
        }
    }
}
