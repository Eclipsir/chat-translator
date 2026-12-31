package evr.chattranslator;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import java.util.HashMap;
import java.util.Map;

/** Posts a translated copy of each foreign Discord notification. */
public class NotificationService extends NotificationListenerService {
    private final Map<String, String> last = new HashMap<>();

    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        if (!OverlayService.DISCORD.equals(sbn.getPackageName())
                || !Translate.prefs(this).getBoolean("notifications", true)) return;
        Notification n = sbn.getNotification();
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
        CharSequence text = n.extras.getCharSequence(Notification.EXTRA_TEXT);
        Parcelable[] all = n.extras.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (all != null && all.length > 0 && all[all.length - 1] instanceof Bundle) {
            CharSequence newest = ((Bundle) all[all.length - 1]).getCharSequence("text");
            if (!TextUtils.isEmpty(newest)) text = newest;
        }
        if (TextUtils.isEmpty(text) || text.toString().equals(last.get(sbn.getKey()))) return;
        String body = text.toString(), key = sbn.getKey();
        last.put(key, body);
        CharSequence title = n.extras.getCharSequence(Notification.EXTRA_TITLE);
        Translate.run(this, body, Translate.to(this), (out, err) -> {
            if (out == null || !body.equals(last.get(key))) return;
            NotificationManager nm = getSystemService(NotificationManager.class);
            // Silent: Discord's own notification already made the sound.
            nm.createNotificationChannel(new NotificationChannel("t", "Translated messages", NotificationManager.IMPORTANCE_LOW));
            nm.notify(key, 1, new Notification.Builder(this, "t").setSmallIcon(R.drawable.icon)
                    .setContentTitle(title).setContentText(out).setStyle(new Notification.BigTextStyle().bigText(out))
                    .setContentIntent(n.contentIntent).setAutoCancel(true).build());
        });
    }

    @Override public void onNotificationRemoved(StatusBarNotification sbn) {
        if (!OverlayService.DISCORD.equals(sbn.getPackageName())) return;
        last.remove(sbn.getKey());
        getSystemService(NotificationManager.class).cancel(sbn.getKey(), 1);
    }
}
