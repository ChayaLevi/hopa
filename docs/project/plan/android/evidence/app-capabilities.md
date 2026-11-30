# App capabilities screen: device check

Device: Samsung SM-S926B (`R5CX20Q5SYA`), Android 17, 2026-11-30.
Build: `0.1.0` debug, `com.hopa.android`.

## What the screen reads

`Capabilities > Apps` lists every launcher entry the phone reports: **376** on
this device, with the version and a system-app mark. Each row opens a card.

- **Typed actions** come from the platform AppFunctions catalogue.
- **Hand-off actions** are the sixteen intents from card 0.1, checked against
  the installed manifests with `PackageManager` (one query per action).
- **Links** come from the link catalogue (`whatsapp://`, `wa.me`, `t.me`, …).
- **Open** says that opening is navigation, not a result.

## Observed on the phone

| App | Typed actions | Hand-off actions | Known links |
|---|---|---|---|
| WhatsApp `v2.26.47.10` | 0, reason shown | 3: `SEND`, `SENDTO`, `SEND_MULTIPLE` | `whatsapp://…`, `https://wa.me/…`, `https://api.whatsapp.com/…` |
| Calendar `v2026.44.0…` | 0, reason shown | 1: `INSERT` (Add to Calendar) | none known |

Both cards also list **Open app settings** (the Settings app does this for any
package) and the note that only file, camera and picker hand-offs return data.

## Typed actions without the assistant role

A debug probe (`FunctionProbe`) called `AppFunctionManager.searchAppFunctions`
in HOPA's own process. It returned `search=0`: an app that is not the default
assistant gets an empty catalogue even though the phone declares 119 functions
across 17 apps. The screen therefore says, in place:

> The hidden screen is not running, so typed actions cannot be read. Links and
> versions below are still real.

It does not invent function names. With the hidden screen (helper) running, the
catalogue falls back to `cmd app_function list-app-functions` per package and the
same cards show the real names, ids and schema versions.

## Not shown here

- **MCP** is a service endpoint, not an installed app, and HOPA has no MCP client
  or endpoint store yet. It belongs to a separate Services section when built.
- **OAuth** is a service-level grant (for example Google Calendar), not a
  property of an APK; it is tracked in 8.11.
