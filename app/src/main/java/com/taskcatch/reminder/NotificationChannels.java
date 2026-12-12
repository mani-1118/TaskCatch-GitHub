package com.taskcatch.reminder;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ContentResolver;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;

import com.taskcatch.R;
import com.taskcatch.data.UserData;

import java.util.Arrays;
import java.util.List;

/**
 * Manages separate Android NotificationChannels and sound preferences for
 * approval requests and scheduled reminders.
 */
public final class NotificationChannels {
    public static final String PREF_APPROVAL_SOUND = "sound_approval";
    public static final String PREF_REMINDER_SOUND = "sound_reminder";
    public static final String PREF_APPROVAL_MUTED = "mute_approval";
    public static final String PREF_REMINDER_MUTED = "mute_reminder";
    public static final String PREF_VIBRATE = "notify_vibrate";

    public static final class SoundOption {
        public final String key;
        public final String label;
        public final int rawResId; // 0 for system default, -1 for mute

        public SoundOption(String key, String label, int rawResId) {
            this.key = key;
            this.label = label;
            this.rawResId = rawResId;
        }

        @Override public String toString() { return label; }
    }

    public static final List<SoundOption> APPROVAL_SOUNDS = Arrays.asList(
            new SoundOption("chime", "TaskCatch Chime (Default)", R.raw.tc_approval_chime),
            new SoundOption("spark", "TaskCatch Spark", R.raw.tc_approval_spark),
            new SoundOption("soft", "TaskCatch Soft Bloom", R.raw.tc_approval_soft),
            new SoundOption("system", "Device Default Sound", 0)
    );

    public static final List<SoundOption> REMINDER_SOUNDS = Arrays.asList(
            new SoundOption("bell", "TaskCatch Bell (Default)", R.raw.tc_reminder_bell),
            new SoundOption("aurora", "TaskCatch Aurora", R.raw.tc_reminder_aurora),
            new SoundOption("pulse", "TaskCatch Pulse", R.raw.tc_reminder_pulse),
            new SoundOption("system", "Device Default Sound", 0)
    );

    private static MediaPlayer activePreview;

    private NotificationChannels() { }

    public static String ensureApprovalChannel(Context context, UserData userData, long userId) {
        String sound = userData.textPreference(userId, PREF_APPROVAL_SOUND, "chime");
        boolean muted = userData.preference(userId, PREF_APPROVAL_MUTED, 0) == 1;
        boolean vibrate = userData.preference(userId, PREF_VIBRATE, 1) == 1;
        return ensureChannel(context, "approval",
                context.getString(R.string.channel_approvals),
                APPROVAL_SOUNDS, sound, muted, vibrate);
    }

    public static String ensureReminderChannel(Context context, UserData userData, long userId) {
        String sound = userData.textPreference(userId, PREF_REMINDER_SOUND, "bell");
        boolean muted = userData.preference(userId, PREF_REMINDER_MUTED, 0) == 1;
        boolean vibrate = userData.preference(userId, PREF_VIBRATE, 1) == 1;
        return ensureChannel(context, "reminder",
                context.getString(R.string.channel_reminders),
                REMINDER_SOUNDS, sound, muted, vibrate);
    }

    private static String ensureChannel(Context context, String prefix, String name,
                                        List<SoundOption> options, String soundKey,
                                        boolean muted, boolean vibrate) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        String id = "tc_" + prefix + "_" + (muted ? "muted" : soundKey) + "_" + (vibrate ? "v" : "nv");

        // Clean up older TaskCatch channels of the same prefix so Settings stays tidy.
        for (NotificationChannel existing : manager.getNotificationChannels()) {
            if (existing.getId().startsWith("tc_" + prefix + "_") && !existing.getId().equals(id)) {
                manager.deleteNotificationChannel(existing.getId());
            }
        }
        if (manager.getNotificationChannel(id) != null) return id;

        int importance = muted ? NotificationManager.IMPORTANCE_DEFAULT : NotificationManager.IMPORTANCE_HIGH;
        NotificationChannel channel = new NotificationChannel(id, name, importance);
        channel.enableVibration(!muted && vibrate);
        if (muted) {
            channel.setSound(null, null);
        } else {
            Uri soundUri = soundUri(context, options, soundKey);
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();
            channel.setSound(soundUri, attrs);
        }
        manager.createNotificationChannel(channel);
        return id;
    }

    public static Uri soundUri(Context context, List<SoundOption> options, String soundKey) {
        for (SoundOption option : options) {
            if (option.key.equals(soundKey)) {
                if (option.rawResId > 0) {
                    return Uri.parse(ContentResolver.SCHEME_ANDROID_RESOURCE + "://"
                            + context.getPackageName() + "/" + option.rawResId);
                }
                return RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
            }
        }
        SoundOption first = options.get(0);
        return first.rawResId > 0
                ? Uri.parse(ContentResolver.SCHEME_ANDROID_RESOURCE + "://"
                + context.getPackageName() + "/" + first.rawResId)
                : RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
    }

    /** Plays a short preview respecting device ringer/notification volume. Returns false if silenced. */
    public static boolean preview(Context context, List<SoundOption> options, String soundKey) {
        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (am != null && am.getRingerMode() == AudioManager.RINGER_MODE_SILENT) {
            return false;
        }
        stopPreview();
        try {
            Uri uri = soundUri(context, options, soundKey);
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
            mp.setDataSource(context, uri);
            mp.setOnCompletionListener(player -> {
                player.release();
                if (activePreview == player) activePreview = null;
            });
            mp.prepare();
            mp.start();
            activePreview = mp;
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static void stopPreview() {
        if (activePreview != null) {
            try {
                if (activePreview.isPlaying()) activePreview.stop();
                activePreview.release();
            } catch (Exception ignored) { }
            activePreview = null;
        }
    }
}
