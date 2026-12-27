package p;
import android.app.*; import android.content.*; import android.os.*; import android.util.Log; import android.view.*;
/** 试全屏时怎么拦系统的上滑：m=rehide 每次抬手后把系统栏再藏一遍，toggle 先放出来再藏，pin=1 用系统的固定应用。 */
public class Pin extends Activity {
    static Pin now; int moves; long late;
    String m = ""; final Handler h = new Handler(Looper.getMainLooper()); int downs, ups, cancels;
    protected void onCreate(Bundle b) { super.onCreate(b); now = this; View v = new View(this); v.setBackgroundColor(0xFF224466); setContentView(v); v.setOnApplyWindowInsetsListener((w, n) -> { Log.i("PIN", "bars nav=" + n.isVisible(WindowInsets.Type.navigationBars()) + " st=" + n.isVisible(WindowInsets.Type.statusBars())); return n; }); getWindow().setDecorFitsSystemWindows(false); go(getIntent()); }
    protected void onNewIntent(Intent i) { super.onNewIntent(i); go(i); }
    void go(Intent i) {
        m = i.getStringExtra("m") == null ? "" : i.getStringExtra("m"); downs = ups = cancels = 0;
        WindowInsetsController c = getWindow().getInsetsController(); c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE); c.hide(WindowInsets.Type.systemBars());
        if (i.getIntExtra("pin", 0) == 4) h.postDelayed(() -> Hold.me.lock(true), 900);
        if (i.getIntExtra("pin", 0) == 5) h.postDelayed(() -> Hold.me.lock(false), 900);
        if (i.getIntExtra("pin", 0) == 1) h.postDelayed(() -> { try { startLockTask(); Log.i("PIN", "asked"); } catch (Exception e) { Log.i("PIN", "" + e); } }, 900); else if (i.getIntExtra("pin", 0) == 2) try { stopLockTask(); } catch (Exception e) { Log.i("PIN", "" + e); }
    }
    void again() {
        WindowInsetsController c = getWindow().getInsetsController(); int t = WindowInsets.Type.systemBars();
        if (m.equals("rehide")) c.hide(t);
        if (m.equals("toggle")) { c.show(t); h.post(() -> c.hide(t)); }
        if (m.equals("nav")) { c.show(WindowInsets.Type.navigationBars()); c.hide(WindowInsets.Type.navigationBars()); }
    }
    public boolean dispatchTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == 0) { downs++; moves = 0; late = 0; } if (a == 2) { moves++; late = Math.max(late, SystemClock.uptimeMillis() - e.getEventTime()); } if (a == 1) ups++; if (a == 3) cancels++;
        if (a == 1 || a == 3) { again(); h.postDelayed(this::again, 120); Log.i("PIN", "touch down " + downs + " up " + ups + " cancel " + cancels + " moves " + moves + " late " + late + " y " + (int) e.getY()); }
        return true;
    }
}
