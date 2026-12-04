# Rest overlay integration

The overlay package owns the native system window and foreground service. The Activity owns the
Compose orb, overlay permission/settings UI, lifecycle signal, and navigation back to training.

## Activity contract (main thread)

- `RestOverlayController.isEnabled(context): Boolean` reads a persisted opt-in (default false).
- `setEnabled(context, enabled)` persists it; disabling stops the service. After enabling, call
  `sync` with the latest session while resumed.
- `hasPermission(context): Boolean` checks `Settings.canDrawOverlays` on every call. The Activity
  requests special access with `Settings.ACTION_MANAGE_OVERLAY_PERMISSION` and its package URI,
  then checks again on resume. This is not a runtime permission dialog.
- `setAppVisible(context, true)` in `onResume`, before `sync`, hides the system windows.
- `setAppVisible(context, false)` in `onStop` lets the already running service show them.
  Avoid using `onPause` as the visibility signal: dialogs can pause a still-visible Activity.
- `sync(context, session: WorkoutSession?)` on snapshot/lifecycle/preference changes starts only
  while marked visible, enabled, permitted, and the session has remaining rest. Call only from
  the resumed Activity to start. Do not start the service from `onStop` or a worker.
- Handle `ACTION_RESUME_WORKOUT = "com.xinghai.starlog.RESUME_WORKOUT"` both on initial creation
  and `onNewIntent` to navigate to the latest active training session.

Schedule reminders from the Activity with the full rest state (including the effect key):

```kotlin
val session = snapshot.activeWorkout?.takeIf { it.finishedAt == null && it.pausedAt == null }
RestNotifications.schedule(context, session?.restEndsAt, snapshot.settings, session?.restPausedAt)
```

The service also observes `RoomStarLogRepository(context).snapshots` when the Activity is gone.
`schedule` is nonblocking: its arguments signal a change; a conflated IO queue reads authoritative
Room state and serializes alarm/notification effects with the receiver and service expiry. A stale
collector cannot replace a newer deadline. Delivery is keyed by session ID and deadline, preserves
a delivered reminder on repeated scheduling, and rechecks Room after posting to reconcile edits. Service controls
mutate the latest matching active workout inside `repository.update`. They call the domain API:
`remainingMs(session)`, `togglePause(session, now = ...)`,
`adjustActiveRest(session, deltaSeconds = -10 / 10, now = ...)`, and `skip(session)`.
`activeRestExercise(session)` supplies the current rest owner and its next full rest duration.
These two new domain APIs are supplied by the parent agent; this change does not implement or
modify the domain layer. The current domain skip signature has no clock argument.
The service routes commands through `applyRestOverlayAction` inside `repository.update`; each
command uses the latest matching session, preserving unrelated exercise settings and timer edits.

## Behavior and limits

- Native 76dp glass bead drawn with layered gradients, a specular highlight, a bright rim and a
  countdown ring. It grows up to 114dp with system font scaling, bounded by available screen size.
  Dragging, animated edge snapping and saved edge/vertical position remain available.
- A translucent lavender/cyan popup provides −10 seconds, +10 seconds, pause/resume, end rest,
  and return to training. The controls have at least 48dp touch targets; labels wrap and the
  popup scrolls within the safe display area. Dark mode uses darker fills and light text.
  Gloss and translucency are self-drawn; no cross-window background blur is requested or promised.
- The popup names the current rest's owning exercise and displays its **next full rest duration**,
  separately from the live remaining countdown and the next unfinished set. For example, an
  exercise configured for 60 seconds with 42 seconds remaining becomes 70 / 52 after +10,
  or 50 / 32 after −10. The domain engine owns clamping, expiry and pause-clock semantics.
  Adjusting a paused rest preserves the pause. A whole-workout pause must be resumed in training.
- If no rest owner can be resolved, adjustment is disabled and the popup asks the user to return.
- Profile uses a purple identity card, yellow/green/cyan statistics and milk-white tinted
  settings groups, with dark variants. Statistics stack at large font scales/narrow widths.
  The default-rest selector is removed; the stored legacy setting remains untouched. Sound,
  vibration, overlay opt-in/permission, notifications, exact alarms, memory and backup remain.
- Default display only. Current display metrics, system-bar/cutout insets, configuration changes,
  and available IME insets bound placement. Neither window takes keyboard focus or captures
  touches across the full screen. Outside touches dismiss the popup and pass to the other app.
- `specialUse` FGS, private unbound service, explicit immutable PendingIntents, low-importance
  ongoing notification with a stop action. Stop disables the saved preference without skipping
  the rest. Revocation, missing/finished workout, skip, or expiry removes the windows/service.
- `START_NOT_STICKY`: process death or OS stop needs a resumed Activity to restart the overlay.
  No boot restart, wake lock, or exact-alarm permission request is added. Existing alarm scheduling
  remains independent of the overlay, with inexact fallback when exact access is unavailable.
- Android/other apps may suppress overlays. Android controls foreground-notification visibility
  when notification permission is denied. Special-use FGS distribution requires Play review.
- No builds or device/emulator tests were run for this worker scope. Device validation is still
  needed for dragging, popup pass-through, rotation/cutouts/IME, foreground transitions, permission
  revocation, notification stop, and alarm races around pause/adjust/skip.

## Concurrency review

- Existing service shutdown uses Room rather than a delayed Activity snapshot. Expiry waits for
  queued overlay commands, and does not overwrite a snapshot observed during its IO check.
  Expired windows hide before IO; expiry verification has a five-second timeout. Timeout cleanup
  preserves pending commands/newly observed live rests and enqueues independent reconciliation.
- A foreground sync during teardown is replayed after that service instance is destroyed, only
  while visible/enabled/permitted. Old instances cannot clear newer lifecycle bookkeeping.
- Repeated schedules and settings changes preserve a delivered reminder for the same session and
  deadline. Alarm cancellation uses FLAG_NO_CREATE to avoid rewriting in-flight intent extras.
- Denied notifications do not consume the delivery token. Exact-alarm scheduling failures remain
  retryable. The foreground notification cache includes notification permission state.
- Room commits and Android notification posting cannot form one transaction here. A post-posting
  read removes a superseded reminder, but cannot retract sound/vibration already started during
  that small race. No database outbox or changes outside this worker scope were introduced.
- A pause processed after its deadline is a no-op per the domain engine. Adjustment expiry and
  duration bounds are delegated to `adjustActiveRest`; the overlay does not invent a new clock.
- These are source-review findings, not runtime test results. No builds or device tests were run.

## Tests and verification for the dopamine-glass update

- Local JVM tests: `app/src/test/java/com/xinghai/starlog/overlay/RestOverlayActionsTest.kt` covers
  exercise ownership, ±10 atomic updates, next full duration, independent/workout pauses,
  sequential taps, reaching zero, stale/finished/missing sessions, pause/resume and ending rest.
- Instrumentation tests: `app/src/androidTest/java/com/xinghai/starlog/ui/profile/ProfileScreenUiTest.kt`
  covers preserved settings/callbacks, legacy default retention, overlay permissions, restore
  confirmation, and a 320dp dark viewport at 2× font scale.
- No Gradle, network access, dependency upgrades, emulator/device runs or screenshot validation
  were performed in this task. All five changed/new Kotlin sources passed local cached Kotlin
  PSI syntax parsing; this is not type checking or a build. The two parent-provided domain APIs
  are present and their signatures match. The supplied tests have not been executed.
  Native overlay positioning, bright/dark desktop readability and TalkBack
  still need device validation; source review is not a visual or runtime pass.

## Existing reference links (not rechecked in this task)

- https://developer.android.com/develop/background-work/services/fgs/service-types#special-use
- https://developer.android.com/about/versions/15/behavior-changes-15#fgs-overlay
- https://developer.android.com/develop/background-work/services/fgs/launch
- https://developer.android.com/reference/android/view/WindowManager.LayoutParams
- https://developer.android.com/reference/android/content/Context
- https://developer.android.com/develop/ui/views/notifications/notification-permission
