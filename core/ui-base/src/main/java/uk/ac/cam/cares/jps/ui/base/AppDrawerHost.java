package uk.ac.cam.cares.jps.ui.base;

public interface AppDrawerHost {
    void openNavigationDrawer();
    /** Opens the profile dialog. Pass the calling fragment's parent fragment manager. */
    void openProfileDialog(androidx.fragment.app.FragmentManager fragmentManager);
    boolean closeNavigationDrawerIfOpen();
}