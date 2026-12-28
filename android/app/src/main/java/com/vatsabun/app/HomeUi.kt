package com.vatsabun.app

import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Ana ekran: alt sekmeler (Sohbetler · Gruplar · Bilgiler), üstte yeşil→turuncu başlık. */
@Composable
fun HomeScreen(onOpenChat: (String) -> Unit, onNewChat: () -> Unit, onNewGroup: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            GradientBar {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BrandLogo(34.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("VatsaBun", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Text(
                            if (Repo.connected) "Bağlı · uçtan uca şifreli" else "Bağlanıyor…",
                            color = Color.White.copy(alpha = 0.9f), fontSize = 12.sp,
                        )
                    }
                }
            }
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                val unread = Repo.chats.sumOf { it.unread }
                NavigationBarItem(
                    selected = tab == 0, onClick = { tab = 0 },
                    icon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Ic(G.CHAT)
                            if (unread > 0) { Spacer(Modifier.width(4.dp)); Text("$unread", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                        }
                    },
                    label = { Text("Sohbetler", fontSize = 10.sp, maxLines = 1) },
                )
                NavigationBarItem(
                    selected = tab == 1, onClick = { tab = 1 },
                    icon = { Ic(G.STATUS) }, label = { Text("Durumlar", fontSize = 10.sp, maxLines = 1) },
                )
                NavigationBarItem(
                    selected = tab == 2, onClick = { tab = 2 },
                    icon = { Ic(G.COMMUNITY) }, label = { Text("Topluluk", fontSize = 10.sp, maxLines = 1) },
                )
                NavigationBarItem(
                    selected = tab == 3, onClick = { tab = 3 },
                    icon = { Ic(G.GROUP) }, label = { Text("Gruplar", fontSize = 10.sp, maxLines = 1) },
                )
                NavigationBarItem(
                    selected = tab == 4, onClick = { if (tab == 4) Nav.settings = null; tab = 4 },
                    icon = { Ic(G.INFO) }, label = { Text("Bilgiler", fontSize = 10.sp, maxLines = 1) },
                )
            }
        },
        floatingActionButton = {
            if (tab == 0 || tab == 3) {
                FloatingActionButton(
                    onClick = { if (tab == 0) onNewChat() else onNewGroup() },
                    containerColor = BrandOrange, contentColor = Color.White,
                ) { Icon(Icons.Filled.Add, contentDescription = "Yeni") }
            }
        },
    ) { pad ->
        androidx.compose.runtime.LaunchedEffect(Unit) { Updater.check() }
        var askedRecovery by rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
        if (Repo.hasRecovery == false && !askedRecovery) RecoveryKeyDialog { askedRecovery = true }
        Column(Modifier.padding(pad).fillMaxSize()) {
            // gelen aramanın ekrana gelmesi için eksik izin varsa hatırlat
            val permCtx = androidx.compose.ui.platform.LocalContext.current
            val focused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
            var hidePerm by remember { mutableStateOf(Store.getString("cs_banner_off") != null) }
            val needPerm = remember(focused) { CallPerms.missing(permCtx) }
            if (needPerm && !hidePerm && CallPrefs.on(Opt.FULL_SCREEN)) {
                Row(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable { Nav.settings = "calls"; tab = 4 }.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Aramalar ekrana gelsin diye izin gerekiyor. Açmak için dokun.", fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Text("Gizle", color = BrandOrange, fontSize = 13.sp, modifier = Modifier.clickable { Store.putString("cs_banner_off", "1"); hidePerm = true }.padding(8.dp))
                }
            }
            val upd = Updater.url
            if (upd != null) {
                val updCtx = androidx.compose.ui.platform.LocalContext.current
                Row(
                    Modifier.fillMaxWidth().background(BrandOrange)
                        .clickable { Updater.install(updCtx) }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Ic(G.UP, 20.dp, Color.White)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        Updater.label(),
                        color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (tab) {
                    0 -> ChatList(groupsOnly = false, onOpenChat = onOpenChat)
                    1 -> StatusTab()
                    2 -> CommunitiesTab(onOpenChat)
                    3 -> ChatList(groupsOnly = true, onOpenChat = onOpenChat)
                    else -> InfoTab()
                }
            }
        }
    }
}

@Composable
private fun ChatList(groupsOnly: Boolean, onOpenChat: (String) -> Unit) {
    val list = Repo.chats.filter { (!groupsOnly || it.isGroup) && it.id !in ChatLock.locked }
    if (list.isEmpty()) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            BrandLogo(96.dp)
            Spacer(Modifier.height(12.dp))
            Text(
                if (!Repo.chatsLoaded) "Sohbetler yükleniyor…"
                else if (groupsOnly) "Henüz grubun yok"
                else "Henüz sohbetin yok",
                fontSize = 18.sp, fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                if (groupsOnly) "＋ düğmesiyle arkadaşlarını e-posta adresleriyle bulup grup kur."
                else "＋ düğmesiyle bir arkadaşını e-posta adresiyle (veya telefon numarasıyla) bul.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp,
            )
        }
        if (!groupsOnly) LockedChatsRow(onOpenChat)
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 88.dp)) {
        items(list, key = { it.id }) { c ->
            ChatRow(c) { onOpenChat(c.id) }
            HorizontalDivider(Modifier.padding(start = 76.dp), color = MaterialTheme.colorScheme.surfaceVariant)
        }
        if (!groupsOnly) item { LockedChatsRow(onOpenChat) }
    }
}

@Composable
private fun ChatRow(c: Chat, onClick: () -> Unit) {
    val title = Repo.title(c)
    val other = Repo.otherMember(c)
    val time = (c.lastMessage?.createdAt ?: c.createdAt)
    Row(
        Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Avatar(title, 52.dp, group = c.isGroup, photo = Extra.photoOf(c))
            if (!c.isGroup && other?.online == true) {
                Box(
                    Modifier.align(Alignment.BottomEnd).padding(1.dp).width(13.dp).height(13.dp)
                        .background(BrandGreen, androidx.compose.foundation.shape.CircleShape)
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (isOfficialChat(c)) { Spacer(Modifier.width(4.dp)); VerifiedBadge(15.dp) }
            }
            Spacer(Modifier.height(2.dp))
            val draft = Drafts.get(c.id)
            Text(
                if (draft.isNotEmpty()) "Taslak: $draft" else Repo.preview(c), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp,
                color = if (draft.isNotEmpty()) BrandOrange else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                fmtListTime(time), fontSize = 12.sp,
                color = if (c.unread > 0) BrandOrange else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            CountBadge(c.unread)
        }
    }
}
