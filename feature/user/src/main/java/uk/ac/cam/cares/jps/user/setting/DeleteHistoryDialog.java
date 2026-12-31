package uk.ac.cam.cares.jps.user.setting;

import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import uk.ac.cam.cares.jps.data.TrajectoryRepository;
import uk.ac.cam.cares.jps.utils.RepositoryCallback;

/** "Delete trajectory history" confirmation and deletion. */
public final class DeleteHistoryDialog {

    private DeleteHistoryDialog() {
    }

    public static void show(Context context, boolean isRecording, TrajectoryRepository repository) {
        Context appContext = context.getApplicationContext();
        if (isRecording) {
            toast(appContext, "Stop recording before deleting your history");
            return;
        }
        new MaterialAlertDialogBuilder(context)
                .setTitle("Delete trajectory history?")
                .setMessage("This clears the history from all your registered phones and cannot be undone. "
                        + "Automatic exposure calculations are NOT removed: stop them under "
                        + "Exposure Calculations. Data still waiting to upload may appear again. "
                        + "The app will restart.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (dialog, which) -> delete(appContext, repository))
                .show();
    }

    private static void delete(Context appContext, TrajectoryRepository repository) {
        toast(appContext, "Deleting history…");
        repository.deleteHistory(new RepositoryCallback<>() {
            @Override
            public void onSuccess(Void unused) {
                // restarting drops everything that screens still hold in memory
                Intent launch = appContext.getPackageManager()
                        .getLaunchIntentForPackage(appContext.getPackageName());
                appContext.startActivity(Intent.makeRestartActivityTask(launch.getComponent()));
                Runtime.getRuntime().exit(0);
            }

            @Override
            public void onFailure(Throwable error) {
                toast(appContext, "Could not delete history. Please try again.");
            }
        });
    }

    private static void toast(Context context, String message) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show();
    }
}
