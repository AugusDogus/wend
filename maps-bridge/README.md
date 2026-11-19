# maps-bridge

An optional LSPosed module that runs inside Google Maps on the Android 10 head unit and tells Wend
what Maps tells no other app. It changes nothing Maps does, except add a stop when Wend asks.
Wend works without it, with the limits below.

## What it reports

- **Where the trip goes** (`TripReporter`, `TripFile`). Maps saves the directions it navigates by
  in its own files (`files/saved_directions.data.cs`,
  `files/directions_as_changed_in_navigation.data.cs`), within 3 s of a trip starting and again
  when its route or stops change. The module reads the destination out of them (the last waypoint:
  its name and address, or its coordinates) and the stops still ahead (the waypoints between it and
  the first, which is the origin or the stop Maps last went on from), and calls `trip` on Wend's
  provider `content://dev.augie.wend.mapstrips`. Without it, Wend cannot resume a trip that Maps does not
  restore: Maps restores none for a trip within about 1 km of its end.
- **Its guidance** (`GuidanceState`, `MapsProgress`). Maps' own navigation state, each time it
  changes, by calling `guidance` on the same provider: whether Maps guides, the step ahead as Maps
  words it (distance and cue, from Maps' own summary and distance wording), Maps' arrow for it,
  the meters and seconds to it, the meters and time left to the next destination (also as Maps
  words them) and the route's time zone, whether the car is on the route, and whether the route
  is done. The module hooks Maps' handler of navigation state changes and reads the state; no
  notification is involved, so it works with Maps' notifications turned off. Wend hears guidance
  only from this: floating Maps' next-turn and "Arrived" cards, resuming after Maps dies, and
  `trip_status` all depend on it. Where Maps itself does not know the distance to the turn (off
  the route), it reports none.
- **Its speed box** (`MapsSpeed`). What Maps' own speed box beside its map shows: the posted
  speed limit and the car's speed, in Maps' units (mph or km/h), by calling `speed` on the same
  provider whenever either changes (`limit` and `speed`, -1 where Maps knows none, and `kmh`).
  Maps keeps both in one holder and tells its view to bind again after every change; the module
  hooks that and reads the holder. Maps' speed setter is found by the two factors it converts
  meters a second with (3.6 and 2.2369363). Without it, floating Maps shows no speed limit.
- **Where its turn card ends** (`TurnCardEdge`). Maps' own next-turn card grows with a second road
  line, lane arrows or a "then" row; the module watches it before each frame Maps draws and calls
  `card` on the same provider with `bottom`, the row just below it on Maps' display (0 while none
  shows), whenever that moves. Floating Maps starts its map below it. The card's class
  (`TurnCardContainerLayout`) and its parts' ids keep their names in Maps' code, so nothing is
  searched for.
- **Its road shields** (`ShieldReporter`). The route shields Maps' own turn card draws in the next
  turn's road ("CA-20 W WEST" with a "20" shield over "CA-20 W"), which its state has as text only:
  the card's line, where each shield lies in it, and each shield rendered as Maps draws it, by
  calling `shields` on the same provider whenever the line changes, or without extras when it has
  no shield. Without it, floating Maps' card shows such a road as plain text.

## Fitting Maps into Wend's card

`PanelStyle` changes Maps' home screen while Maps sits in Wend's panel (Wend's own display, not
the main one), finding each view by its resource name, which Maps keeps:

- the Explore / You / Contribute tabs (`footer_container`) and Maps' map buttons
  (`map_controls_container`, `on_map_secondary_action_button_container`) are hidden; Maps' own
  calls to show them are held, and remembered. Planning a route, the footer holds Start, so it
  stays;
- outside navigation and route planning the explore sheet (`custom_slider_container`) slides
  below the card (hidden, Maps would hide its buttons too);
- the search bar, or while planning a route its start and end, becomes Wend's glass in a
  continuous 16 dp shape, 12 dp in from the card's edges on three sides (Wend's spacing unit;
  28 − 12, concentric with the card's corners), with Maps' own capsule and the Lens chip removed;
- the turn card (16 dp, 12 dp in), the speed box (16 dp, 12 dp from the card's side and the trip
  sheet) and the trip or route sheet (28 dp top corners) are drawn in Wend's glass in place of
  Maps' fills and shadows; their contents stay Maps' own. Maps setting a background again (the
  compass does on each turn) is held like a visibility;
- Re-center, which takes the speed box's place once the map is moved, becomes a capsule of
  Wend's glass in the same spot, its icon and label Maps' own;
- in navigation the compass becomes Wend's 48 dp glass button, its right edge 12 dp in; the
  route sheet's round buttons take the fill Wend's buttons have on glass, as do the trip sheet's
  close and routes buttons;
- in navigation Maps' map buttons (search along the route, report, sound) and its voice button
  go, and one glass button of Wend's (`NavMenu`) takes their place, 12 dp above the trip sheet.
  It opens into a capsule of search, report and sound (on, alerts only, muted), each pressing
  Maps' own button. Report grows it into a panel of what can be reported, with Maps' own icons
  and names, read from Maps' report sheet, which opens out of sight behind it (its scrim too);
  a choice presses Maps' tile, More moves the panel to Maps' next page, and Maps closing its
  sheet (after a report, or timed out) closes the panel. While Maps takes the trip sheet away
  under its report sheet, a picture of the trip sheet stays in its place.

While Wend grows Maps out of its card or shrinks it back (cropping Maps' surface from its top left),
Wend tells Maps the motion by broadcast, and `WindowMotion` keeps Maps' glass on the window's moving
edges: the trip sheet, speed box and menu ride its bottom, the menu and compass its right, and the turn
card eases up or down by the status bar's height, so nothing is cut off and then snaps back.

Fullscreen looks the same, so nothing changes look as Maps grows out of the card or back into it:
the turn card and search bar sit 12 dp under the status bar, and Maps' left column (the trip
sheet, and the turn card as wide as it) moves 12 dp in, like the speed box.

## Adding and removing stops

`TripStops` changes the stops of the trip Maps guides through Maps' own navigation, as Maps' own
buttons do: Maps keeps guiding and keeps its destination, and reroutes. Nothing shows on screen
but the new route. Wend's `add_stop` and `remove_stop` agent tools ask with ordered broadcasts:

```
adb shell am broadcast -a dev.augie.wend.mapsbridge.ADD_STOP -p com.google.android.apps.maps \
    --es place "'Chevron, 1099 S State St, Ukiah, CA'" --ei request 1
adb shell am broadcast -a dev.augie.wend.mapsbridge.REMOVE_STOP -p com.google.android.apps.maps \
    --ei position 1 --ei request 2
# Broadcast completed: result=1
```

- Adding: Maps finds the place from its text itself (as for a directions link's text) and decides
  where among the stops ahead it goes; on the emulator each new stop went first.
- Removing: `position` counts the stops ahead from 1, the next. Maps counts its route's waypoints
  from where the car is, so the position after the last stop is the destination, which Maps
  would remove too; Wend asks only for stops Maps reported ahead.

Result 1 means the module took the ask. Maps' answer comes as a call of `stop` on Wend's provider
with `request`, `done`, and `problem` when Maps changed nothing (Maps was not guiding, or found no
such place). Maps answered within about a second on the emulator.

Maps' code is obfuscated with new names each release, so `MapsNavigation` finds what it calls by
what it does, with [DexKit](https://github.com/LuckyPray/DexKit), once per Maps build (360 ms on
the emulator), and keeps the names in Maps' `files/wend-maps-bridge-names.properties`:

- the NavigationControllerAdapter's add method, the one method that uses the string
  `NavigationControllerAdapter.addWaypointToRoute.GuidanceSDK`; its parameter is Maps' waypoint;
- its remove method, the one that uses `NavigationControllerAdapter.removeWaypointFromRoute.GuidanceSDK`
  and takes an index (another takes a waypoint);
- the waypoint's builder, which the waypoint's one static method without parameters returns, and
  its method without parameters that returns the waypoint;
- the builder's text field, the one String field of it that the code using
  `directionsShortcut_%s` writes (Maps' directions shortcut, which also routes to typed text).

The adapter itself is taken as Maps makes it while guiding, so stops can be changed from the first
guidance after Maps starts. The adapter has more: `removeNextWaypointFromRoute`, `setRoutes`,
`start`, `switchRoute` and `switchRouteWithUndo` (each names its trace the same way).

## Ending guidance and switching routes

`TripStops` also takes `dev.augie.wend.mapsbridge.END_NAVIGATION`, which ends Maps' guidance as
Maps' own end-navigation button does (the NavigationControllerAdapter's one method that takes a
boolean, called with true as that button does; Maps then shows the trip's route with Start), and
`ROUTES` and `SWITCH_ROUTE` (extra `route`), answered as above, `ROUTES` with the routes as JSON in
the extra `dev.augie.wend.mapsbridge.ROUTES`.

`MapsRoutes` reads the routes from Maps' guidance and switches through Maps' own switch. What it
reads is found the first time Wend asks (a second on the emulator) and kept in Maps'
`files/wend-maps-bridge-routes.properties`:

- the switch: the adapter's method that uses `NavigationControllerAdapter.switchRoute.GuidanceSDK`;
- the route set Maps guides by: the adapter's other method that takes a route id and says
  `Guidance not running` reads it through a field of the adapter, a field of that, a static
  getter of the guidance, and the guidance's getter of the route set;
- the guided route: what the adapter's waypoint removal (`Waypoint index to remove: %d was not in
  the range of the current route's waypoints.`) takes from the route set;
- each route's id: the String field of a route that the adapter's route switch reads;
- each route's travel time and roads: what Maps' description of an alternative route (string
  resource `ACCESSIBILITY_ALTERNATE_ROUTE_DESCRIPTION`, "Alternate route %1$s via %2$s") reads
  from a route, its one Duration getter (Maps' own copy of java.time) and the String field that
  the code of `VIA_ROADS` ("via %1$s") also reads. The resource ids are read from Maps.

Maps keeps alternatives in its guidance only for a while after guidance starts: on the emulator,
a trip to San Francisco had three routes for some seconds after starting, then the guided one
alone. A switch then worked: Maps guided along the I-580 route, and its card said 2 hr 14 min.

## Replacing the trip

While Maps guides, a navigation link makes it ask the driver "Exit navigation?" first. Maps routes
every request that would replace its screen through a reset interceptor, which shows that
question and, on yes, resets Maps' activity (stopping the guidance) and runs the request.
`TripReplacer` answers yes at once, through that same code, for links Wend sent with the extra
`dev.augie.wend.REPLACE_TRIP`, so Wend's `navigate_to` replaces the trip and its stops in one
step. Android hands Maps each intent with the app that sent it (`ReferrerIntent.mReferrer`, which
an intent's extras cannot forge); the module drops the mark from any intent not sent by Wend.

The interceptor is found with the rest (`MapsNavigation`): the class that logs `Tried to register
ResetInterceptor %s when %s is still registered.`, its one method that takes a Runnable (the
ask), its interface's method without parameters (the stop), and the one method that calls that
stop and the unregistering that logs `Tried to unregister a nonexistent ResetInterceptor.` (the
activity's reset). Without them, Maps asks the driver as usual.

Wend takes these calls from Maps' own uid only (`MapsTrips`). The module holds no stable connection
to Wend, so Wend's process dying does not take Maps with it.

## Asking it from adb

Any sender that may manage activity stacks (Wend, `adb shell`) can ask where Maps is going:

```
adb shell am broadcast -a dev.augie.wend.mapsbridge.TRIP -p com.google.android.apps.maps
# Broadcast completed: result=1, data="Motel 6 Ukiah, CA - North, 1340 N State St, Ukiah, CA 95482", extras: ...
```

Result 0 means Maps has no saved trip. The extras are `stops` (those still ahead, in order),
`latitude`, `longitude` (when Maps saved them) and `savedAt` (ms). Asking also makes the module
report to Wend again. Maps must be running. Sending Maps somewhere needs no module:

```
adb shell am start -a android.intent.action.VIEW -d "google.navigation:q=1340+N+State+St,+Ukiah,+CA"
```

## Installing

Needs root with LSPosed (Zygisk). Build `:maps-bridge:assembleDebug`, install the APK, enable the
module in LSPosed for Google Maps, and restart Maps. Its log tag is `wend-maps-bridge`.

## What can break it

- A Maps that saves its directions in another file or shape: `TripFile` then finds no destination,
  and Wend resumes trips as without the module (it presses Start where Maps restores a route).
  Checked against Maps 26.43.
- A Maps whose turn card is no longer a `TurnCardStepCueTextView` named `top_cue_text`, or draws
  its shields otherwise than as a `ReplacementSpan`: Wend then shows roads as text. Checked against
  Maps 26.43.
- A Maps without the reset interceptor `TripReplacer` looks for: Maps asks "Exit navigation?" before
  Wend's `navigate_to` replaces a trip, and keeps it unless the driver says yes. Checked against
  Maps 26.43.
- A Maps whose code no longer has the three things `MapsNavigation` looks for, or has several of
  one: the module logs which, and Wend's `add_stop` and `remove_stop` say Maps' stops were not found (`list_routes` and `switch_route`
  the same for routes); all else
  works. Checked against Maps 26.43.
- A Maps whose code no longer has what `GuidanceState` looks for (its state handler, summary,
  arrow renderer, or the progress `MapsProgress` reads): the module logs which, and Wend hears no
  guidance. Checked against Maps 26.43.
