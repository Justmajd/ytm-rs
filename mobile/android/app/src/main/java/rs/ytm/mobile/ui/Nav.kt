package rs.ytm.mobile.ui

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

enum class Tab(val label: String) { Home("Home"), Explore("Explore"), Search("Search"), Library("Library"), Jam("Jam") }

sealed interface Screen {
    data object Root : Screen
    data class Album(val browseId: String) : Screen
    data class Artist(val browseId: String) : Screen
    data class Playlist(val id: String) : Screen
    data class Browse(val browseId: String, val params: String?, val title: String) : Screen
    data object SignIn : Screen
    data object Settings : Screen
}

/** A back stack per tab, as phones' music apps keep them. */
class Nav {
    var tab by mutableStateOf(Tab.Home)
        private set
    private val stacks = Tab.entries.associateWith { mutableStateListOf<Screen>(Screen.Root) }
    var playerOpen by mutableStateOf(false)

    val stack get() = stacks.getValue(tab)
    val top: Screen get() = stack.last()

    fun select(t: Tab) {
        if (t == tab) {
            // Tapping the current tab goes back to its root.
            val s = stacks.getValue(t)
            while (s.size > 1) s.removeAt(s.lastIndex)
        }
        tab = t
    }

    fun open(s: Screen) {
        playerOpen = false
        stack.add(s)
    }

    /** False when there's nothing to go back to. */
    fun back(): Boolean {
        if (playerOpen) {
            playerOpen = false
            return true
        }
        if (stack.size > 1) {
            stack.removeAt(stack.lastIndex)
            return true
        }
        if (tab != Tab.Home) {
            tab = Tab.Home
            return true
        }
        return false
    }
}
