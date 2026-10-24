# Body-axis flight controls

Version 0.1.2 stores the skier's complete body-to-world attitude as a unit quaternion. Radio pitch,
roll and yaw rotate about the current body axes, including when the skier is sideways or upside down.
The three angular-rate components are integrated together with an axis-angle increment each physics
tick, then normalized. Flight input is independent of the rendering frame rate.

At Minecraft yaw zero, the body faces world +z with its head along +y. The reference frame's +x is
the skier's left. Positive pitch rotates about +x (front flip), positive roll about +z (right roll),
and positive yaw about -y (right twist). Calibration, deadband, expo, and the four-tick flight grace
period are preserved. Pitch and roll reach 18 degrees per
tick; yaw reaches 17. Tucking multiplies these limits by 1.4. All three rates coast down on release.

Version 0.1.3 maps channel 2 to left throttle and channel 3 to right pitch (channels are one-based in
the settings). Old defaults are migrated automatically; other custom bindings are preserved. Left throttle
accelerates above its middle and brakes below it on the ground, with a neutral deadband. High throttle
automatically tucks the skier, beginning above 60% deflection and releasing below 40%; speed alone does
not trigger tucking while radio controls are active. Throttle never commands
a jump or a flip. Right pitch pulled back past 60% charges a ground jump; returning toward the middle
releases the jump. In the air, right pitch commands forward/backward flips. A duplicate throttle/pitch
binding cannot feed throttle into flight pitch. Keyboard controls remain available. Ground turning can
be set from 40 to 500 degrees per second, and both radio input and ski physics support the upper limit.

Version 0.1.5 changes the tucked sliding drag from one half to one eighth of standing drag. The cubic
drag law therefore gives approximately 200% of standing terminal downhill speed on the same surface
and slope. It does not change the 1.4 tuck rotation multiplier or the default pitch, roll and yaw rates.
The stored energy, slope, friction and airborne portions still affect the speed of an actual run.

The main Ski settings now expose an aerial rate limit from 60 to 1440 degrees per second, including
tucking. Its default is 504 degrees per second, preserving the existing rates. It scales all three
body-axis controls and caps their rates immediately when the setting is reduced in flight. Mouse yaw
retains its existing world-axis response. The limit is saved as `air_rate` and copied into the local
skier's physics state; other clients continue to receive the resulting quaternion.

The Radio settings have a separate jump binding. Click it, then press a USB joystick button or move
a spare transmitter switch channel into its active position. Both ordinary buttons and two/three-position
switches exported as axes are supported. A button already held when binding begins must be released
and pressed again. Movement channels cannot also be learned as jump switches, so throttle still cannot
command a jump. Holding the binding charges the jump; releasing it jumps. With a separate binding,
pitch no longer charges ground jumps and retains its airborne flips. Clearing restores the pitch-stick
jump. Keyboard jump remains available, and settings screens suppress radio movement and jumping.
Bindings and switch direction survive a restart; losing the device or changing devices clears live input.
At large GUI scales, long route notes move into tooltips and optional raw channel diagnostics are hidden
when needed to keep all settings and jump binding controls on screen.

Mouse yaw still turns about world up, with the previous ski-following response. Its angular motion
is resolved onto body axes for trick counters. Pitch, roll and twist counters are separate from the
quaternion, since a quaternion alone cannot distinguish zero turns from one or more complete turns.
Mixed-trick names remain the existing heuristic based on these signed counters and peak tilt.

Landings compare body up with world up, accepting up to 55 degrees. Pure body-axis yaw leaves this
tilt unchanged. On landing the horizontal projection of body forward becomes the ski heading; the
mouse baseline is rebased without changing the world attitude or either camera mode. The remaining
tilt recovers with shortest-arc quaternion interpolation. A vertical forward vector keeps the last
defined heading. Half a pitch turn plus half a roll turn is not counted as two whole flips.

The model and first-person camera use the same interpolated world attitude, accounting for vanilla's
model axes and relative mouse look. The optional level view omits trick tilt and keeps radio yaw as
horizontal camera turning. Neither mode reconstructs the attitude from Euler angles.

## Multiplayer

The `ski:attitude` packet contains the player ID and four quaternion components. The server replaces
the ID with the sender's, normalizes the rotation, and relays an upright attitude for a player without
skis. Invalid or zero-length quaternions become identity. The client ignores its own echoes and uses
shortest-arc interpolation for other players. An unchanged attitude is resent once per second for
players who have just begun tracking the skier. Taking skis off clears the received trick attitude.

Client and server should both use the updated release. The packet ID differs from the old two-angle `ski:flip`
packet, and the NeoForge network protocol is version 2.

## Verification

Use the Java 21 installation configured in `gradle.properties` as `JAVA_HOME` for the wrapper.

```powershell
.\gradlew.bat :1.21.1-fabric:test :1.21.1-fabric:build :1.21.1-neoforge:build
.\gradlew.bat :1.21.1-fabric:runServer -PskiProbe
.\gradlew.bat :1.21.1-neoforge:runServer -PskiProbe
.\gradlew.bat :1.21.1-neoforge:runData
```

The tests cover signed axes, yaw after 90-degree roll and pitch, simultaneous angular velocity,
normalization during long mixed flights, body-axis counters, landing tilt, full-turn and opposite-sign
interpolation, packet round trips and validation, and camera/model agreement. The server probe also
compares real grounded travel under equal constant drive, with stored energy disabled, and checks that
the tucked terminal speed is approximately twice the standing speed. Additional tests cover unchanged
default tuck rotation, configurable rate caps, jump button/switch capture and release, reserved movement
channels, switch direction and hysteresis, keyboard priority, and settings persistence. It also
checks landing/view continuity and packet relay with a real player, then runs the existing pistes plus
body yaw, simultaneous roll/yaw, and yaw after pitching near 90 degrees. Probe worlds are development
worlds: the probe builds pistes in them.

For a manual check, try simultaneous roll/yaw with the radio, then pitch to about 90 degrees and yaw.
Repeat with the level view enabled and watch the same skier from another updated client. Automated
checks do not substitute for testing the physical radio or first-person comfort in a running client.
