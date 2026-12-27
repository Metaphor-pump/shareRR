package dev.sharerr

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsUpgradeTest {
    // A normal run writes and reads in one process. Use -e settingsPhase seed on the
    // old APK, then -e settingsPhase verify after install -r, to exercise an upgrade.
    @Test fun preferencesAndPerAccountRulesKeepTheirValues() {
        val app=InstrumentationRegistry.getInstrumentation().targetContext
        val phase=InstrumentationRegistry.getArguments().getString("settingsPhase")
        val namespace="test-sharerr-settings-upgrade-reader"
        val first="90901"
        val second="90902"
        val rules=listOf(Rule(Kind.USER,"101"),Rule(Kind.WORD,"测试词"),Rule(Kind.SOURCE,"测试端",false))
        val other=listOf(Rule(Kind.SOURCE,"另一个来源"))
        val saved=Preferences("知乎蓝","夜间蓝","定时",19,-2,"方形")
            .with(Option.HIDE_HOT_SEARCH,true).with(Option.DIVIDERS,true).with(Option.CARDS,false)
            .with(Option.TAP_CLOSE,false).with(Option.AVATARS,false).with(Option.POSTER_DARK,true)
            .with(Option.PLAY_NEXT,false).with(Option.MOVIE_MUTED,false).with(Option.FAB_LEFT,true)
            .with(Option.FILTER_QUOTED,false).with(Option.DO_NOT_DISTURB,true).with(Option.UNREAD,false)
            .with("feedQuality","原图").with("detailQuality","缩略图").with("commentQuality","仅在非计费网络使用原图")
            .with("tabs","消息|时间线").with("sidebar","热门微博|收藏|搜索")
            .with("notifyMinutes","60").with("nightStart","1120").with("quietEnd","485")
            .with("wallpaper","c2062df0-04e3-45cd-ba33-43b3e696cf27")
        val file=app.getSharedPreferences(namespace,Context.MODE_PRIVATE)
        if(phase!="verify") {
            val old=PreferenceStore(app,namespace)
            old.change(saved)
            old.select(first)
            old.updateRules(rules)
            old.select(second)
            old.updateRules(other)
            // Wait for asynchronous writes before the instrumentation process exits.
            assertTrue(file.edit().putBoolean("seeded",true).commit())
            if(phase=="seed") return
        }
        try {
            assertTrue(file.getBoolean("seeded",false))
            val previous=file.all
            val reopened=PreferenceStore(app,namespace)
            assertEquals(saved,reopened.config)
            reopened.select(first)
            assertEquals(rules,reopened.rules)
            reopened.select(second)
            assertEquals(other,reopened.rules)
            assertEquals(previous,file.all)
            reopened.change(reopened.config.with(Option.CARDS,true))
            val edited=PreferenceStore(app,namespace)
            assertEquals(saved.with(Option.CARDS,true),edited.config)
            edited.select(first)
            assertEquals(rules,edited.rules)
        } finally {
            file.edit().clear().apply()
        }
    }
}
