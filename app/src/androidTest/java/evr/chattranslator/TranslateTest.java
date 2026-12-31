package evr.chattranslator;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import android.content.Context;
import android.util.Log;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class TranslateTest {
    private String go(String text, boolean online) throws Exception {
        Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Translate.prefs(c).edit().putBoolean("online", online).commit();
        String[] r = new String[2];
        CountDownLatch l = new CountDownLatch(1);
        long t = System.currentTimeMillis();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() ->
                Translate.run(c, text, "en", (o, e) -> { r[0] = o; r[1] = e; l.countDown(); }));
        boolean ok = l.await(150, TimeUnit.SECONDS);
        Log.i("TrTest", "online=" + online + " [" + text + "] -> " + r[0] + " | err=" + r[1] + " | "
                + (System.currentTimeMillis() - t) + "ms");
        assertTrue("no answer at all", ok);
        return r[0];
    }
    @Test public void normal() throws Exception { assertNotNull(go("Hola amigos, ¿cómo están todos hoy?", true)); }
    @Test public void shortText() throws Exception { assertNotNull(go("hola", true)); }
    @Test public void phoneOnly() throws Exception { assertNotNull(go("Mañana vamos a jugar al fútbol en el parque", false)); }
    @Test public void google() throws Exception {
        String s = Online.google("buenos días a todos", "en"); Log.i("TrTest", "google " + s); assertNotNull(s);
    }
    @Test public void myMemory() throws Exception {
        String s = Online.myMemory("buenos días a todos", "en"); Log.i("TrTest", "mymemory " + s); assertNotNull(s);
    }
}
