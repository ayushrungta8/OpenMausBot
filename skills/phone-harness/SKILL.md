---
name: phone-harness
description: "Control, inspect, test, or automate a physical Android phone connected to OpenMausBot over USB or a configured paired wireless debugging connection. Use for explicit Android, USB phone, ADB, mobile-app, tapping, typing, swiping, scrolling, screenshot, or phone-screen requests."
---

# Phone Harness

Use the `phone` tools for every requested Android action. Never replace them
with Bash, raw `adb`, `subprocess`, an emulator, manual network connections, or Tailscale.

1. Call `status` before the first action. If the device is missing or
   unauthorized, stop and ask the person to reconnect the USB cable or their configured paired wireless phone. Press `wakeup`
   before the first action; it leaves a screen that is already on as it is. If
   the phone asks for a PIN, pattern, or password, stop and ask the user to
   unlock it.
2. Call `open_app` with the human app name. Do not scan the launcher first.
   Use `list_apps` only when the name is ambiguous or not found, then pass the
   package name.
3. Call `read_screen` before choosing a target. After that, to act and see the
   result, put the action and `read_screen` in one `batch`. Prefer `tap_text`;
   use `screenshot` and pixel `tap` only when accessibility text cannot
   identify the target.
4. Use `swipe`, `type_text`, and `press` for interaction. When you know the
   next few steps, put them in one `batch`, and end the batch where the next
   screen is uncertain, such as after a step that may open a dialog. To wait
   for content to load, add a `wait` step to the batch, not Bash `sleep`.

The tools operate the user's real phone. Navigate and read only what the task
needs. Stop before sending, posting, purchasing, booking, deleting, changing
settings, entering protected information, or accepting an unexpected legal or
security prompt unless the user has explicitly authorized that exact action.

Use `request_sms_code` when a user-authorized task reaches an SMS verification
step. Focus the verification field first and identify the app and submit button.
The card lets the user enter the code privately in the current direct chat.
After the tool returns, read the screen and continue the original task.
Ask the user to complete password, payment, and government ID entry directly
on the phone. Never request protected input in an ordinary chat message.
