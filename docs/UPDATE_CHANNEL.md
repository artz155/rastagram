# Local update channel

`scripts/update-origin.py` serves one `update.json` and one explicitly named
APK from a dedicated directory. It uses only Python 3 standard-library modules.
It does not serve `dist`, change the existing server on port 8099, set up a
firewall rule, start a background service, or publish anything. Stop it with
Ctrl+C.

## Prepare the two files

Create a dedicated directory such as `C:\AyuRust\update-origin\Allowlist`.
Keep it writable only by trusted local accounts. Place only the approved,
signed APK and `update.json` there, not the signing key or the whole build
output. The APK name must end in `.apk` and consist of ASCII letters, digits,
hyphens, underscores and single dots, with each dot-separated part starting
with a letter or digit. Windows device names are not allowed. Use an ordinary
local path, not a Windows network share, symlink or junction. The server
validates the release files at startup and rechecks them on each request.

Example manifest for the Android emulator (replace the example versions and
filename with the actual APK metadata):

```json
{
  "versionCode": 2,
  "versionName": "0.1.1",
  "url": "http://10.0.2.2:18099/AyuRust-0.1.1.apk",
  "notes": "What changed"
}
```

The APK must have the same application ID and signing key as the installed
app, and the manifest's `versionCode` must match the APK and be greater than
the installed version. Use an absolute URL reachable by the Android device.
Use a new APK filename for a new version. Stop the origin before replacing
the files, prepare the new APK before the manifest, and restart with the
new APK name. The server intentionally returns `404` for previous APK names.

## Windows: loopback or home LAN

From the repo root in PowerShell, start on loopback (the default):

```powershell
python .\scripts\update-origin.py --directory C:\AyuRust\update-origin\Allowlist --apk AyuRust-0.1.1.apk --port 18099
```

Check the files and the absence of listing from another terminal:

```powershell
curl.exe -i http://127.0.0.1:18099/update.json
curl.exe -I http://127.0.0.1:18099/AyuRust-0.1.1.apk
curl.exe -i http://127.0.0.1:18099/
```

Expect `200` for the manifest and APK, `Cache-Control: no-store` on the
manifest, and `404` for `/`. Only exact paths and `GET`/`HEAD` work. There is
no directory listing, and links, junctions and other reparse points are not
followed.

For an explicit home LAN test, stop the loopback instance and start on the
Windows Ethernet address instead:

```powershell
python .\scripts\update-origin.py --bind 192.168.1.52 --port 18099 --directory C:\AyuRust\update-origin\Allowlist --apk AyuRust-0.1.1.apk
```

Check `http://192.168.1.52:18099/update.json` from another device on the same
trusted LAN. If testing an APK URL over LAN HTTP, use that same LAN host in
the manifest, not `127.0.0.1` or `10.0.2.2`. Check the Ethernet address
again if DHCP changes it. `--bind` accepts only literal IPv4 loopback and
RFC 1918 addresses (`10/8`, `172.16/12`, `192.168/16`); it rejects wildcard,
public, shared `100.64/10`, link-local, hostname and IPv6 addresses. It does
not identify which adapter owns an RFC 1918 address; choose the Ethernet
address, not a VPN address.

If Windows Firewall blocks LAN access, the owner must explicitly allow
inbound **TCP 18099** for the Python executable on the current **Public**
profile, scoped to local address `192.168.1.52` and only the trusted clients'
remote IPs (or the trusted LAN subnet if necessary). Keep the rule limited
to this network, remove or disable it when done, and don't open the port
on the router or allow all remote IPs. The origin has no authentication:
any client that reaches it can fetch both files. Do not use LAN mode on an
untrusted network.

## Android compatibility

Use **Settings → Updates → Check for updates**. The manifest URL can also be
bundled at build time using `-Payu.updateUrl=<manifest URL>`. For the Android
emulator use `http://10.0.2.2:18099/update.json` with the loopback origin.

An ordinary build only allows cleartext HTTP for `10.0.2.2`, `localhost`
and `127.0.0.1`. A home build can opt in to one additional private IPv4
address with `-Payu.updateLanHost=192.168.1.52`; use the same address in the
manifest URL and the APK URL. If the address changes, use trusted HTTPS or
build with the new address. Use LAN HTTP only on a trusted home network.

Install the first compatible APK manually and open it once. With a configured
URL and notification permission, Android schedules periodic checks for newer
versions. The home feed requires an unmetered network; Android may delay
checks. The application does not automatically download or install APKs. For phone
testing, the GitHub Release assets are the primary channel:
`https://github.com/artz155/rastagram/releases/latest` contains `*-uni.apk`,
`*-arm.apk`, `*-x86.apk` and the optional debug-channel update. Install the APK
over the previous release with the same package and signing key; do not
uninstall it, or the AyuRust session is lost.
Set a higher `-Payu.versionCode` for each subsequent build and keep the signer
consistent. An equal or older version does not trigger a notification.

The background notification path was exercised on an isolated Android 15
emulator with a synthetic loopback feed. A forced job posted the notification,
and a second successful fetch of the same version did not repost it. This
does not establish real-world check intervals or connectivity from a phone.

## External hosting is not part of a LAN setup

No Cloudflare tunnel or GitHub publication is needed for LAN use. Only if the
owner later explicitly approves external hosting and the exact APK, a stable
[named Cloudflare Tunnel](https://developers.cloudflare.com/tunnel/get-started/)
would require a Cloudflare-managed domain and `cloudflared` on the origin
host. Keep this server on loopback, create a remotely managed tunnel, route
`updates.<domain>` to `http://127.0.0.1:18099`, and use the stable HTTPS
hostname in both URLs. Keep the connector token out of the repo and app.
Decide who can download the APK before adding a public route: the current
client has no Cloudflare Access authentication. Do not embed an ephemeral
`trycloudflare.com` URL in the app.

## Run the integration tests

```powershell
python -B -m unittest discover -s scripts -p test_update_origin.py -v
```

Tests use synthetic files in a temporary directory and ephemeral loopback
ports. They do not bind to the LAN or touch port 8099.
