package io.github.michealsizemore1.beyondstride

import android.app.Application

/** App start: sets up the 🔒 app lock for every screen. */
class BsApp : Application() {
    override fun onCreate() {
        super.onCreate(); AppLock.install(this)
        try { io.github.michealsizemore1.beyondstride.run.CcEngine.checkMovedPhone(this) } catch (e: Exception) { }   // new phone: put Life back from life_backup.json
        try { io.github.michealsizemore1.beyondstride.run.SysHealth.install(this) } catch (e: Exception) { }
        try { io.github.michealsizemore1.beyondstride.run.Seasons.install(this) } catch (e: Exception) { }
        try { io.github.michealsizemore1.beyondstride.run.TabSpeed.install(this) } catch (e: Exception) { }   // ⏱ System health → Tab speed   // 🎨 Settings → Theme (seasonal themes)   // 🩺 screen use (Settings → System health)
        // One time: decaf Caramel Brulée lattes logged before they counted toward liquids.
        Thread { try { io.github.michealsizemore1.beyondstride.run.DecafCatchUp.run(this) } catch (e: Exception) { }
            // One time: natural sugar (fruit, vegetables, plain dairy) rechecked on every food already logged.
            try { io.github.michealsizemore1.beyondstride.run.SugarRecheck.run(this) } catch (e: Exception) { } }.start()
    }
}
