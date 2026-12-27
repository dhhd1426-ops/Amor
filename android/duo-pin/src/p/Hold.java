package p;
import android.accessibilityservice.*; import android.util.Log; import android.view.*; import android.view.accessibility.*;
/** 无障碍服务接管触摸：锁着时手指先到这儿，再原样交给全屏那一页，系统的手势收不到。安卓 13 起。 */
public class Hold extends AccessibilityService {
    static Hold me;
    final TouchInteractionController.Callback cb = new TouchInteractionController.Callback() {
        public void onMotionEvent(MotionEvent e) { Pin p = Pin.now; if (p != null) p.dispatchTouchEvent(e); }
        public void onStateChanged(int s) { Log.i("PIN", "state " + s); }
    };
    protected void onServiceConnected() { me = this; Log.i("PIN", "svc"); }
    /** 先开触摸探索，系统说开好了再挂回调：早挂的那次会丢，手指被拦住却没人收到。 */
    void lock(boolean v) {
        AccessibilityServiceInfo i = getServiceInfo(); int f = AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE | AccessibilityServiceInfo.FLAG_SEND_MOTION_EVENTS;
        TouchInteractionController c = getTouchInteractionController(0);
        AccessibilityManager m = getSystemService(AccessibilityManager.class);
        if (v) m.addTouchExplorationStateChangeListener(new AccessibilityManager.TouchExplorationStateChangeListener() {
            public void onTouchExplorationStateChanged(boolean on) {
                Log.i("PIN", "explore " + on); if (!on) return;
                m.removeTouchExplorationStateChangeListener(this);
                new android.os.Handler(getMainLooper()).postDelayed(() -> { c.registerCallback(getMainExecutor(), cb); Log.i("PIN", "hooked"); }, 150);
            }
        });
        i.flags = v ? i.flags | f : i.flags & ~f; setServiceInfo(i);
        if (!v) c.unregisterCallback(cb);
        Log.i("PIN", "lock " + v);
    }
    public void onAccessibilityEvent(AccessibilityEvent e) {} public void onInterrupt() {}
}
