package uk.ac.cam.cares.jps.timeline;

import android.net.Uri;
import android.os.Bundle;
import android.view.View;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.GravityCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.navigation.NavController;
import androidx.navigation.NavDeepLinkRequest;
import androidx.navigation.NavDestination;
import androidx.navigation.NavOptions;
import androidx.navigation.fragment.NavHostFragment;

import dagger.hilt.android.AndroidEntryPoint;
import uk.ac.cam.cares.jps.timeline.databinding.ActivityMainBinding;
import uk.ac.cam.cares.jps.ui.base.AppDrawerHost;

@AndroidEntryPoint
public class MainActivity extends AppCompatActivity implements AppDrawerHost {
    private ActivityMainBinding binding;
    @Nullable
    private NavController navController;

    private final OnBackPressedCallback drawerBackCallback = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            closeNavigationDrawerIfOpen();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        setupDrawer();
    }

    private void setupDrawer() {
        NavHostFragment navHostFragment = (NavHostFragment)
                getSupportFragmentManager().findFragmentById(R.id.nav_host_fragment);
        if (navHostFragment != null) {
            navController = navHostFragment.getNavController();
        }

        final int navInitLeft = binding.appNavView.getPaddingLeft();
        final int navInitTop = binding.appNavView.getPaddingTop();
        final int navInitRight = binding.appNavView.getPaddingRight();
        final int navInitBottom = binding.appNavView.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(binding.appNavView, (v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(
                    navInitLeft + bars.left,
                    navInitTop + bars.top,
                    navInitRight + bars.right,
                    navInitBottom + bars.bottom);
            return insets;
        });
        ViewCompat.requestApplyInsets(binding.appNavView);

        binding.appDrawerLayout.addDrawerListener(new DrawerLayout.SimpleDrawerListener() {
            @Override
            public void onDrawerOpened(@NonNull View drawerView) {
                drawerBackCallback.setEnabled(true);
            }

            @Override
            public void onDrawerClosed(@NonNull View drawerView) {
                drawerBackCallback.setEnabled(false);
            }
        });
        getOnBackPressedDispatcher().addCallback(this, drawerBackCallback);

        binding.appNavView.setNavigationItemSelectedListener(item -> {
            binding.appDrawerLayout.closeDrawer(GravityCompat.START);
            return navigateTopLevel(item.getItemId());
        });

        if (navController != null) {
            navController.addOnDestinationChangedListener((controller, destination, arguments) -> {
                int destId = destination.getId();
                int menuId = menuIdForDestination(destId);
                if (menuId != 0) {
                    binding.appDrawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED);
                    binding.appNavView.setCheckedItem(menuId);
                } else {
                    if (binding.appDrawerLayout.isDrawerOpen(GravityCompat.START)) {
                        binding.appDrawerLayout.closeDrawer(GravityCompat.START);
                    }
                    binding.appDrawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED);
                }
            });
        }
    }

    private int menuIdForDestination(int destId) {
        if (destId == uk.ac.cam.cares.jps.timelinemap.R.id.timeline_fragment) {
            return uk.ac.cam.cares.jps.timelinemap.R.id.nav_timeline_map;
        }
        if (destId == uk.ac.cam.cares.jps.user.R.id.weekly_trends) {
            return uk.ac.cam.cares.jps.timelinemap.R.id.nav_weekly_trends;
        }
        if (destId == uk.ac.cam.cares.jps.user.R.id.exposure_overview) {
            return uk.ac.cam.cares.jps.timelinemap.R.id.nav_calculated_exposures;
        }
        if (destId == uk.ac.cam.cares.jps.user.R.id.compare_trips) {
            return uk.ac.cam.cares.jps.timelinemap.R.id.nav_compare_trips;
        }
        if (destId == uk.ac.cam.cares.jps.user.R.id.mode_breakdown) {
            return uk.ac.cam.cares.jps.timelinemap.R.id.nav_mode_breakdown;
        }
        return 0;
    }

    private boolean navigateTopLevel(int menuItemId) {
        if (navController == null) {
            return false;
        }
        NavDestination current = navController.getCurrentDestination();
        int currentId = current != null ? current.getId() : 0;

        if (menuItemId == uk.ac.cam.cares.jps.timelinemap.R.id.nav_timeline_map) {
            if (currentId != uk.ac.cam.cares.jps.timelinemap.R.id.timeline_fragment) {
                if (!navController.popBackStack(uk.ac.cam.cares.jps.timelinemap.R.id.timeline_fragment, false)) {
                    navigateByDeepLink(uk.ac.cam.cares.jps.utils.R.string.timeline_fragment_link, false);
                }
            }
            return true;
        }

        int targetDestId = 0;
        int deepLinkRes = 0;
        if (menuItemId == uk.ac.cam.cares.jps.timelinemap.R.id.nav_weekly_trends) {
            targetDestId = uk.ac.cam.cares.jps.user.R.id.weekly_trends;
            deepLinkRes = uk.ac.cam.cares.jps.utils.R.string.weekly_trends_link;
        } else if (menuItemId == uk.ac.cam.cares.jps.timelinemap.R.id.nav_calculated_exposures) {
            targetDestId = uk.ac.cam.cares.jps.user.R.id.exposure_overview;
            deepLinkRes = uk.ac.cam.cares.jps.utils.R.string.exposure_overview_link;
        } else if (menuItemId == uk.ac.cam.cares.jps.timelinemap.R.id.nav_compare_trips) {
            targetDestId = uk.ac.cam.cares.jps.user.R.id.compare_trips;
            deepLinkRes = uk.ac.cam.cares.jps.utils.R.string.compare_trips_link;
        } else if (menuItemId == uk.ac.cam.cares.jps.timelinemap.R.id.nav_mode_breakdown) {
            targetDestId = uk.ac.cam.cares.jps.user.R.id.mode_breakdown;
            deepLinkRes = uk.ac.cam.cares.jps.utils.R.string.mode_breakdown_link;
        }

        if (targetDestId != 0) {
            if (currentId != targetDestId) {
                navigateByDeepLink(deepLinkRes, true);
            }
            return true;
        }
        return false;
    }

    private void navigateByDeepLink(@StringRes int linkResId, boolean popToTimeline) {
        if (navController == null) {
            return;
        }
        Uri uri = Uri.parse(getString(linkResId));
        NavDeepLinkRequest request = NavDeepLinkRequest.Builder.fromUri(uri).build();
        NavOptions.Builder options = new NavOptions.Builder().setLaunchSingleTop(true);
        if (popToTimeline) {
            options.setPopUpTo(uk.ac.cam.cares.jps.timelinemap.R.id.timeline_fragment, false);
        }
        navController.navigate(request, options.build());
    }

    @Override
    public void openNavigationDrawer() {
        if (binding != null) {
            binding.appDrawerLayout.openDrawer(GravityCompat.START);
        }
    }

    @Override
    public boolean closeNavigationDrawerIfOpen() {
        if (binding != null && binding.appDrawerLayout.isDrawerOpen(GravityCompat.START)) {
            binding.appDrawerLayout.closeDrawer(GravityCompat.START);
            return true;
        }
        return false;
    }
}
