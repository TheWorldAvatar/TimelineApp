package uk.ac.cam.cares.jps.network.di;

import android.content.Context;

import com.android.volley.RequestQueue;
import com.android.volley.toolbox.Volley;

import javax.inject.Singleton;

import okhttp3.HttpUrl;
import uk.ac.cam.cares.jps.utils.OkHttpStack;
import dagger.Module;
import dagger.Provides;
import dagger.hilt.InstallIn;
import dagger.hilt.android.qualifiers.ApplicationContext;
import dagger.hilt.components.SingletonComponent;
import uk.ac.cam.cares.jps.network.DatesWithTrajectoryNetworkSource;
import uk.ac.cam.cares.jps.network.DatasetLayerNetworkSource;
import uk.ac.cam.cares.jps.network.TrajectoryNetworkSource;
import uk.ac.cam.cares.jps.network.TripAgentNetworkSource;

import uk.ac.cam.cares.jps.network.ExposureCalculationAgentNetworkSource;
import uk.ac.cam.cares.jps.network.ExposureFeatureInfoNetworkSource;

@Module
@InstallIn(SingletonComponent.class)
public class NetworkModule {
    @Provides
    @Singleton
    public TrajectoryNetworkSource provideTrajectoryNetworkSource(RequestQueue requestQueue, @ApplicationContext Context context) {
        return new TrajectoryNetworkSource(requestQueue, context);
    }

    @Provides
    @Singleton
    public DatesWithTrajectoryNetworkSource provideDatesWithTrajectoryNetworkSource(RequestQueue requestQueue, @ApplicationContext Context context) {
        return new DatesWithTrajectoryNetworkSource(requestQueue, context);
    }

    @Provides
    @Singleton
    public DatasetLayerNetworkSource provideDatasetLayerNetworkSource(RequestQueue requestQueue, @ApplicationContext Context context) {
        return new DatasetLayerNetworkSource(requestQueue, context);
    }

    @Provides
    @Singleton
    public TripAgentNetworkSource provideTripAgentNetworkSource(RequestQueue requestQueue, @ApplicationContext Context context) {
        return new TripAgentNetworkSource(requestQueue, context);
    }

    @Provides
    @Singleton
    public ExposureCalculationAgentNetworkSource provideExposureCalculationAgentNetworkSource(RequestQueue requestQueue, @ApplicationContext Context context) {
        return new ExposureCalculationAgentNetworkSource(requestQueue, context);
    }

    @Provides @Singleton
    public ExposureFeatureInfoNetworkSource provideExposureFeatureInfoNetworkSource(@ApplicationContext Context context) {
        // CHANGED: this source no longer uses the app-wide shared RequestQueue. It gets its own queue whose HTTP
        // stack connects straight to the origin server (origin_ip in network_config.xml), bypassing Cloudflare's
        // 100 s limit. Every other network source keeps the shared queue and still goes through Cloudflare.
        // Leave origin_ip empty to use normal DNS for this source as well.
        String hostname = HttpUrl.get(context.getString(uk.ac.cam.cares.jps.utils.R.string.host_with_port)).host();
        String originIp = context.getString(uk.ac.cam.cares.jps.utils.R.string.origin_ip);
        RequestQueue directQueue = Volley.newRequestQueue(context, OkHttpStack.withHostOverride(hostname, originIp));
        return new ExposureFeatureInfoNetworkSource(directQueue, context);
    }
}