# Timeline App
- [Timeline App](#timeline-app)
  - [Features](#features)
  - [Development Setup](#development-setup)
    - [Prerequisites](#prerequisites)
    - [Stack](#stack)
    - [App](#app)
      - [Local configuration files](#local-configuration-files)
      - [Login](#login)
      - [Network Endpoint](#network-endpoint)
      - [Mapbox](#mapbox)
      - [Sensor logging config](#sensor-logging-config)
      - [Exposure datasets](#exposure-datasets)
      - [Resource files](#resource-files)
    - [Backend endpoints used by the app](#backend-endpoints-used-by-the-app)
  - [Design document](#design-document)
    - [App and backend services interactions](#app-and-backend-services-interactions)
    - [App Architecture](#app-architecture)
      - [app](#app-1)
      - [feature](#feature)
      - [core](#core)
      - [core-ui](#core-ui)
    - [Trajectory visualisation sequence diagram](#trajectory-visualisation-sequence-diagram)
    - [Trips and exposure calculation](#trips-and-exposure-calculation)
    - [Sensor data collection related design document](#sensor-data-collection-related-design-document)
  - [Third-party components and licensing](#third-party-components-and-licensing)


This is an Android app for recording sensor data, visualising user trajectories and calculating the environmental exposure along them.

## Features
- User login (Keycloak, OpenID Connect)
- Record sensor data, including location, acceleration, ambient light, noise level etc., with optional auto-start recording
- Visualise daily trajectories on a map, split into dwells and trips and coloured by type or activity
- Calculate exposures along a day's trajectory: tick datasets, set a radius if needed, and the server calculates them automatically. The checklist comes from the [server](#exposure-datasets)
- Show up to 3 exposure datasets as layers on the map
- Calculated Exposures: month overview of which days have results. A day without results links to the automatic calculation page
- Compare Trips: compare 2 to 4 days side by side against a baseline, showing how much time each day's exposure was calculated over
- Weekly Exposure Trends: charts of an exposure metric over 1M, 6M or 1Y
- In-app Help & Guide, FAQ and replayable app tour

> Deleting history from within the app (Auto-delete and Delete All History Data in Timeline Settings) is not implemented yet.

## Development Setup
### Prerequisites
- Android Studio with JDK 17
- Android SDK 34 (`compileSdk` and `targetSdk` are 34, `minSdk` is 26)
- A running stack (see below), a Mapbox public access token and a Mapbox downloads token

### Stack
This app serves as a frontend application and should be connected to a running stack for the complete functionalities.
The stack should include the following services:
- SensorLoggerMobileAppAgent
- AccessAgent
- UserAgent
- TrajectoryQueryAgent
- TripAgent
- ExposureCalculationAgent
- ExposureFeatureInfoAgent
- Geoserver and GeoServerJwtProxy
- Keycloak

Please refer to [timeline-stack](https://github.com/cambridge-cares/TheWorldAvatar/tree/main/Deploy/stacks/timeline) for more information about development and production setup.

### App
#### Local configuration files
Three configuration files are git-ignored so that credentials and addresses are never committed. Copy each template from the `config_templates` folder of its module to the location below, then edit it.

| Template | Copy to | What to set |
|---|---|---|
| [core/login/src/main/config_templates/auth_config.json](core/login/src/main/config_templates/auth_config.json) | `core/login/src/main/res/raw/auth_config.json` | Keycloak client and `discovery_uri` |
| [core/utils/src/main/config_templates/network_config.xml](core/utils/src/main/config_templates/network_config.xml) | `core/utils/src/main/res/values/network_config.xml` | `host_with_port` and the agent endpoint paths |
| [core/utils/src/main/config_templates/developer_config.xml](core/utils/src/main/config_templates/developer_config.xml) | `core/utils/src/main/res/values/developer_config.xml` | `mapbox_access_token` |

The templates contain an example internal address (`10.0.94.242`). Replace it with your own stack address.

#### Login
Add the client configuration and auth service information to `auth_config.json` (copied as described above) in the core/login module.

`authorization_endpoint_uri`, `token_endpoint_uri`, `registration_endpoint_uri` and `user_info_endpoint_uri` can be left blank and the app will retrieve these uri with the `discovery_uri` provided.

It is recommended to use Keycloak version 25.0.6 and include the user ID in the Keycloak JWT token by: 
- Opening the Keycloak Admin Console in your browser and logging in
- Select the realm 'timeline' from the dropdown menu
- Go to clients tab on the left hand side. 
- Select twa-timeline-app, then client scopes. 
- Under client scopes select twa-timeline-app-dedicated and select add mapper. 
  - Select by configuration
  - Scroll to select Subject (sub)
  - Ensure add to access token and add to introspection are toggled 
  - Name the mapper
  - Click save to apply the changes. 
- To debug the access token you can print it to console and use jwt.io to check if the gisub claim contains the user ID instead of the default user identifier. 

#### Network Endpoint
Set the stack address in `host_with_port` in `network_config.xml` (copied as described above) in the core/utils module. The same file lists the agent endpoint paths, see [Backend endpoints used by the app](#backend-endpoints-used-by-the-app).
> Example of `host_with_port` http://localhost:3838

#### Mapbox
Two Mapbox tokens are needed:
- **Public access token**: add it as `mapbox_access_token` in `developer_config.xml`. It is used by the app at runtime.
- **Secret downloads token** (scope `DOWNLOADS:READ`): add `MAPBOX_DOWNLOADS_TOKEN=<token>` to `local.properties` in the project root (git-ignored). [settings.gradle](settings.gradle) uses it to download the Mapbox SDK, and the build will fail to resolve the SDK without it.

See the Mapbox [credential setup guide](https://docs.mapbox.com/android/maps/guides/install/#configure-credentials) for how to create them.

#### Sensor logging config
The physical sensor pulling frequency is configured in [sensor_config.json](./core/sensor/src/main/assets/sensor_config.json). The available values can be found from [Android sensor overview](https://developer.android.com/develop/sensors-and-location/sensors/sensors_overview#sensors-monitor).

The frequency of flushing data to the local source and uploading data to the remote server is configured in [sensor_settings_config.json](./core/sensor/src/main/assets/sensor_settings_config.json).

#### Exposure datasets
The calculation checklist comes from `exposure-feature-info-agent/timeline/getDatasets`, which returns `iri`, `name` and `permitted_calculation_types` for each dataset. Only types whose name starts with `Trajectory` can be run on a timeline, and datasets with none are not offered. Ticking a dataset registers every such type at the radius entered (50 m if blank).

[exposure_datasets.json](./core/model/src/main/resources/exposure_datasets.json) is still used for drawing datasets on the map and for fallback units:

```json
{
  "id": "parks",
  "name": "Parks",
  "layer": "cambridge_parks",
  "iri": "https://theworldavatar.io/kg/<dataset-uuid>",
  "calculations": [ { "type": "TrajectoryArea", "distance": "400" } ]
}
```

| Field | Meaning |
|---|---|
| `id` | Unique |
| `name` | Label shown in the app |
| `layer` | Optional GeoServer layer name, without `twa:`. Defaults to `name` in lowercase with spaces replaced by underscores |
| `iri` | Dataset IRI in the knowledge graph |
| `raster` | Optional, `true` for raster data |
| `calculations` | Calculation types and their fallback `unit`. `type` and `distance` are required by the parser but no longer decide what is calculated |

A malformed file or a duplicate `id` stops the app when the list is loaded.

Raster layers are currently only requested within a fixed Singapore bounding box (`MIN_LON` to `MAX_LAT` in `DatasetLayerManager`), so rasters elsewhere are not shown.

#### Resource files
Due to GitHub repo size limitation and version control principle, some of the binary resource files may not be uploaded to GitHub. If the build reports missing drawables, find them from [dropbox](https://www.dropbox.com/scl/fo/930lk4k3lvkav6hqts4y8/ADA97XfhCI-xaa7NUQOk4s4?rlkey=lsqhp3bbzl98r3pee8f0fd1ry&st=7cxbcfin&dl=0) and place the files to your project.

```
feature
|_ user
   |_ src
      |_ main
         |_ res
            |_ drawable
```

### Backend endpoints used by the app
Paths are relative to `host_with_port` and are defined in `network_config.xml`.

| Purpose | Path |
|---|---|
| Upload sensor data | `sensorloggermobileappagent/update_for_timeline` |
| Register phone to user | `user-agent/registerPhone` |
| Create trajectory layer | `trajectoryqueryagent/createLayer` |
| Dates that have data | `trajectoryqueryagent/getDatesWithData` |
| Trajectory GeoJSON (WFS) | `geoserver-jwt-proxy/geoserver/twa/wfs` |
| Raster layers such as NDVI (WMS) | `geoserver-jwt-proxy/geoserver/twa/wms` |
| Register, list and delete exposure schedules | `exposure-calculation-agent/timeline/schedules` |
| Delete trajectory history | `sensorloggermobileappagent/timeline/trajectories` |
| Exposure feature info and datasets | `exposure-feature-info-agent/sql/timeline`, `exposure-feature-info-agent/timeline/getDatasets` |

## Design document

### App and backend services interactions
```mermaid
flowchart LR
    %% Define subgraph for server
    subgraph TimelineStack
        ontop[ontop]
        blazegraph[blazegraph]
        Postgres[Postgres]
        Geoserver[Geoserver]
        Geoserver-jwt-proxy[Geoserver-jwt-proxy]
        UserAgent[UserAgent]
        Keycloak[Keycloak]
        SensorLoggerAgent[SensorLoggerAgent]
        TrajectoryAgent[TrajectoryAgent]
        TripAgent[TripAgent]
        ExposureCalcAgent[ExposureCalculationAgent]
        ExposureInfoAgent[ExposureFeatureInfoAgent]
    end

    TimelineApp[TimelineApp]
    PhoneLocalStorage["Phone Local Storage<br>(implemented with SQLite)"]

    %% Connections
  SensorLoggerAgent -->|answer SPARQL query| ontop
  TimelineApp -->|Send collected data periodically| SensorLoggerAgent
  SensorLoggerAgent -->|"Store dataIRI and timeseriesIRI mapping (managed by timeseries client)"|blazegraph 
  SensorLoggerAgent -->|Store timeseries data and some kg concepts| Postgres

  Geoserver -->|Connect to the database to retrieve location timeseries data directly| Postgres
  UserAgent -->|Store user id to phone mapping| Postgres
  Keycloak -->|Store user and realm setting| Postgres

  TimelineApp -->|trigger generation of geoserver layers| TrajectoryAgent
  TrajectoryAgent -->|create geoserver layer| Geoserver

  Geoserver-jwt-proxy -->|"Get GeoJson layer for visualisation<br>with verified login info"| Geoserver
  TimelineApp -->|Get trajectory geojson for visualisation| Geoserver-jwt-proxy

  TimelineApp -->|trigger exposure calculation| ExposureCalcAgent
  TimelineApp -->|get exposure feature info and datasets| ExposureInfoAgent

  TimelineApp -->|Get user ID to phone ID mapping| UserAgent
  TimelineApp -->|Login related| Keycloak

  PhoneLocalStorage --> TimelineApp

    TimelineApp --> PhoneLocalStorage

    %% Styles for categories
    classDef TimelineStack fill:#c2f0e9,stroke:#2a7f77,stroke-width:1px;
    classDef trajectory fill:#ffd9b3,stroke:#cc6600,stroke-width:1px;
    classDef user fill:#ffcccc,stroke:#cc0000,stroke-width:1px;
    classDef sensor fill:#b8d7ff,stroke:#0055bd,stroke-width:1px;
    classDef exposure fill:#e6ccff,stroke:#7a3db8,stroke-width:1px;
    classDef app fill:#aeebbc,stroke:#317d01,stroke-width:1px;

    class SensorLoggerAgent sensor;
    class TrajectoryAgent,Geoserver-jwt-proxy trajectory;
    class TripAgent,ExposureCalcAgent,ExposureInfoAgent exposure;
    class UserAgent,Keycloak user;
    class TimelineApp,PhoneLocalStorage app;
```
This diagram shows the interactions between the TimelineApp, remote services and local storage interactions. 
- Green boxes: app related and hosted on phone
- Orange boxes: trajectory visualisation
- Red boxes: user and login related services
- Blue boxes: sensor data recording
- Purple boxes: trips and exposure calculation

Relevant agents
- [SensorLoggerMobileAppAgent](https://github.com/cambridge-cares/TheWorldAvatar/tree/main/Agents/SensorLoggerMobileAppAgent) 
  - Down sampled and add timeseries sensor data to Postgres
  - Add ontop mapping for OntoDevice mobile app sensors
  - Add timeseries triples to blazegraph
- [GeoServerJwtProxy](https://github.com/cambridge-cares/TheWorldAvatar/tree/main/Agents/utils/GeoServerJwtProxy)
  - Check Bearer token validity. 
  - Extract the user ID to form the User IRI and forward the request to Geoserver to make sure the user is retrieving his/her own trajectories
- TripAgent, ExposureCalculationAgent and ExposureFeatureInfoAgent
  - Detect trips from the trajectory, calculate exposures against datasets and provide dataset and feature information for the app. See the [TheWorldAvatar repository](https://github.com/TheWorldAvatar/TheWorldAvatar) for each agent's README.
- [UserAgent](https://github.com/cambridge-cares/TheWorldAvatar/tree/main/Agents/UserAgent)
  - Add mapping of user ID to app ID to Postgres
- [TrajectoryQueryAgent](https://github.com/cambridge-cares/TheWorldAvatar/tree/main/Agents/TrajectoryQueryAgent)
  - Create virtual table in Geoserver for trajectory visualisation
  - Add ontop mapping for device and sensors following [OntoDevice](https://github.com/TheWorldAvatar/ontology/tree/main/ontology/ontodevice)

### App Architecture
```mermaid
flowchart TD
    app

    subgraph core
    coreData[core-data]
    coreLogin[core-login]
    coreModel[core-model]
    coreNetwork[core-network]
    coreSensor[core-sensor]

    subgraph core-ui
    coreUiBase[core-ui-base]
    coreUiImpl[core-ui-impl]
    end

    coreUtils[core-utils]
    end
    style core fill:#D5F5E3,stroke:#27AE60,stroke-width:2px,color:#333

    subgraph feature
    featureTimeline[feature-timeline]
    featureUser[feature-user]
    end
    style feature fill:#FFE4B5,stroke:#FFB347,stroke-width:2px,color:#333

    app --> featureTimeline
    app --> featureUser
    app --> coreUiBase
    app --> coreUtils

    featureTimeline --> coreUiBase
    featureTimeline --> coreUiImpl
    featureTimeline --> coreUtils
    featureTimeline --> coreData
    featureTimeline --> coreModel
    featureTimeline --> coreSensor
    featureTimeline --> coreLogin

    featureUser --> coreUiBase
    featureUser --> coreUiImpl
    featureUser --> coreUtils
    featureUser --> coreData
    featureUser --> coreModel
    featureUser --> coreSensor
    featureUser --> coreLogin

    coreUiImpl --> coreLogin
    coreUiImpl --> coreData
    coreUiImpl --> coreUtils
    coreUiImpl --> coreUiBase

    coreSensor --> coreUtils
    coreSensor --> coreLogin
    coreSensor --> coreUiBase
    coreSensor --> coreData

    coreNetwork --> coreUtils
    coreNetwork --> coreModel

    coreLogin --> coreUtils

    coreData --> coreNetwork
    coreData --> coreLogin
    coreData --> coreModel
    coreData --> coreUtils
```

The diagram shows the dependencies between modules.
#### app
All other module should **never** depend on the app module to avoid cyclic dependency.
- app: highest level container of the app. It contains Application and Activity level settings and hosts navigation graph of the app.
  
#### feature
Modules under feature are in UI layer. They **should not** have dependency on each other and can only depends on core modules.
- feature-user: contains all fragments, viewmodels and resources files for all user related functions, such as 
  - landing page
  - user setting page
  - sensor setting page
  - exposure calculation settings, calculated exposures overview, trip comparison and weekly trends
  - help documents (Help & Guide, FAQ)
- feature-timeline: contains all fragments, viewmodels and resources for map and trajectory visualisation functions.

#### core
Modules in core are mainly in data layer or designed to be shared by other modules. They can depends on other core modules but **should not** depend on feature or app modules. To make modules easy to be reused, some modules may contain ui components (ViewModel), network source and repository.
- core-sensor: sensor recording related code. It consists of 
  - source:
    - network: responsible for sending data to remote service
    - database: manage app local storage for files backup
    - handler: manage all physical sensor and the data collection
    - activity: manage the call to activity recognition API
    - state: corresponding to sensor collection state at runtime (/in memory) and storage in local SharedPreference file
    - worker: launch tasks on worker thread
  - ui: viewmodel for recording state
  - data: repository files  
- core-login: contains login related code, such as authentication state management and sending request to auth server for login and logout.
  - Contain its own network source and repository
  - Take reference from [AppAuth](https://github.com/openid/AppAuth-Android)
- core-network: Timeline app specific network sources
- core-data: Timeline app specific repositories
- core-model: consist of shared data models
- core-utils: contains shared settings and util functions, such as network setting and Mapbox setting.

#### core-ui
- core-ui-base: contains all static UI files, such as themes, colors, values, drawables and static UI component.
- core-ui-impl: contains shared ViewModel and UI components that use the shared ViewModel. ViewModel placed in this folder can be referenced by fragments in different `feature` modules and usually have Activity lifecycle (eg. App preference setting, user account state).

### Trajectory visualisation sequence diagram
```mermaid
sequenceDiagram
    participant App
    participant TrajectoryQueryAgent
    participant Ontop
    participant Blazegraph
    participant Geoserver
    participant Postgres
    participant GeoServerJwtProxy

    %% --- Create geoserver layers with TrajectoryQueryAgent ---
    
    rect rgba(161, 255, 206,0.2)
    App->>TrajectoryQueryAgent: /createLayer
    TrajectoryQueryAgent->>Geoserver: create layer using SQL view
    TrajectoryQueryAgent->>Ontop: add ontop mapping for devices
    TrajectoryQueryAgent->>App: return to App
    end

    %% --- Retrieving trajectory from geoserver ---
    rect rgba(255,182,193,0.2)
    App->>GeoServerJwtProxy: geoserver visualisation request with Bearer token
    GeoServerJwtProxy->>GeoServerJwtProxy: verify the validity of the Bearer token
    GeoServerJwtProxy->>GeoServerJwtProxy: extract the user id info from the Bearer token<br/> and form the user IRI with the id
    GeoServerJwtProxy->>Geoserver: forward the visualisation request with user IRI
    Geoserver->>Postgres: fetch data to form geojson data using SQL view <br/>(Geoserver internally handles this)
    Geoserver->>GeoServerJwtProxy: geojson data for the requested trajectory
    GeoServerJwtProxy->>App: forward the Geoserver response back
    end
```
The above diagram illustrates the interactions between the app and remote services when the app visualises trajectory. 
- Blue box: call TrajectoryQueryAgent to create SQL view layers in Geoserver and add ontop mapping to Ontop. *Notice*: This block is called each time the app visualises trajectory. Repeatedly calling the `/createLayer` endpoint won't cause multiple layers generation. 
- Pink box: the actual visualisation call is sent to GeoserverJwtProxy and Geoserver.

### Sensor data collection related design document
Please refer to the [sensor module](core/sensor/README.md) for more details. 

### Trips and exposure calculation
Exposure results are calculated on the server for a day's trajectory. The app sends requests to the agents listed in [Backend endpoints used by the app](#backend-endpoints-used-by-the-app) and presents the results in three screens, all reachable from the side menu: Calculated Exposures, Compare Trips and Weekly Exposure Trends. 

The app does not run calculations itself. Under profile icon > Exposure Calculations, the user selects calculation types per dataset and taps Start calculating, which registers a schedule on the server for each. Running schedules are listed, and can be stopped, on the same page. Removing one deletes its results. The stack must set `TIMELINE_EXPOSURE_SCHEDULER_ENABLED=true`.

The app does not request trip processing. The trip agent's own scheduler does it, so the stack must set `TIMELINE_TRIP_SCHEDULER_ENABLED=true`.

Each automatic calculation is a dataset, a calculation type and a buffer distance, the radius around the path that counts as "near". The datasets drawn on the map (up to 3) are chosen on the same page, independently of the checklist.

## Third-party components and licensing
The repository is released under the licence in [LICENSE.txt](LICENSE.txt).

- **Mapbox Maps SDK and hosted map styles are proprietary.** They require Mapbox tokens (see [Mapbox](#mapbox)) and are subject to Mapbox's terms and usage billing. The app uses Mapbox's hosted light and dark styles.
- The other libraries (AndroidX, Material Components, Hilt/Dagger, Room, WorkManager, OkHttp, Volley, AppAuth, CircleIndicator) are open source under the Apache 2.0 licence.

## To do: features shown in the app but not implemented
These buttons currently only open a "not implemented" dialog. Each needs to be built, or removed from the UI.

| Feature | Where | What needs to be done |
|---|---|---|
| Privacy Settings | Profile pop-up and user page | Decide which settings it offers (for example data sharing or retention), add the screen, and add server support for any setting that affects stored data. |
| Health Report | Profile pop-up and user page | Define what the report contains, which exposure results it is built from, then add the screen and any summary endpoint it needs. |
| Location History | Profile pop-up and user page | Define how it differs from the Timeline Map and Calculated Exposures. Remove it if they already cover the need. |
| Edit Profile | Account page | Link to the identity provider's account page (the simplest option), or build a form that updates the user through its API. |
| Update Password | Account page | Start the identity provider's update-password flow. The app should not handle the password itself. |
| Delete Account | Account page | Add a confirmed, authenticated deletion that removes the login account, trajectory history, exposure schedules and results, registered phones and local app data. |

Code: `UserDialogFragment.java` (feature/timeline), `UserFragment.java` and `AccountSettingFragment.java` (feature/user).
