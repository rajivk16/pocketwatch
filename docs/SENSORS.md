# Sensors

What Pocketwatch can read on each kind of laptop, and how to add what's missing. The Laptop tab in the app and
`pocketwatch doctor` on the laptop both show what this laptop reports.

| Reading | Windows | macOS | Linux |
| --- | --- | --- | --- |
| Processor, memory, drives, network, uptime | yes | yes | yes |
| Battery level, charging, time left | yes | yes | yes |
| Battery health (wear) | yes | yes (no admin) | yes (where the kernel reports it) |
| Wi-Fi signal | yes | yes | yes (`iw`, else `/proc/net/wireless`) |
| NVIDIA graphics (load, temperature, power) | yes (`nvidia-smi`) | n/a | yes (`nvidia-smi`) |
| AMD graphics | through HWiNFO | n/a | yes (kernel `amdgpu`) |
| Processor temperature | through HWiNFO | no (see below) | yes (kernel sensors) |
| Fan speeds | through HWiNFO | no | yes (where the kernel exposes them) |
| Drive temperatures | through HWiNFO | no | where the kernel exposes them |

The agent always runs as you, never as administrator, so it reads what the system shares with ordinary
programs. Where that's not enough, a helper that does run with more rights can hand the readings over.

## Windows: HWiNFO

Windows only gives processor temperature, fan speeds and drive temperatures to programs running as
administrator. [HWiNFO64](https://www.hwinfo.com) (free) can read them and publish the ones you choose where the
agent can read them as you.

1. Install HWiNFO64. Sensors-only mode is enough.
2. Make it start at sign-in with administrator rights: from an administrator PowerShell window, run
   `scripts\setup-hwinfo.ps1` from the Pocketwatch release (it registers a sign-in task and starts HWiNFO now).
3. In HWiNFO's **Sensors** window, right-click each reading you want (for example *CPU Package*, your fans and
   drive temperatures) and choose **Report value in Gadget**.

Within a few seconds the app shows them, marked *from HWiNFO*. HWiNFO leaves its last values behind when it
closes, so the agent uses them only while HWiNFO is running; if it stops, the app says so.

To undo: `Unregister-ScheduledTask -TaskName "HWiNFO for Pocketwatch"` (as administrator), and untick the
readings in HWiNFO.

## Linux: kernel sensors

Temperatures and fans come from the kernel's hardware monitoring (the same source `sensors` prints). If the app
shows *Needs helper* for them:

```sh
sudo apt install lm-sensors      # or dnf / pacman / zypper
sudo sensors-detect              # answer the defaults, then let it load the modules
```

Restart the agent (`systemctl --user restart pocketwatch`, or sign out and in). Some laptops need a specific
driver (for example `thinkpad_acpi`, `asus-wmi`, `dell-smm-hwmon`); `sensors-detect` names it.

## macOS

macOS keeps processor temperature and fan speeds behind administrator rights, so the agent shows what it shares
freely: battery (with health and temperature), drives, network and Wi-Fi. If you run a tool that reads more with
administrator rights, it can feed Pocketwatch through the helper file below.

## The helper file (any system)

Any program can give the agent extra readings by writing `~/.pocketwatch/sensors.json` (in `PW_HOME` if you set
it) at least every 15 seconds:

```json
{
  "updated": 1765100000.0,
  "cpu_temp_c": 71.5,
  "cpu_package_w": 18.2,
  "mobo_temp_c": 44.0,
  "fan_rpm": [2400, 2100],
  "disk_temp_c": [38],
  "list": [{"label": "VRM", "value": 61.0, "unit": "°C"}]
}
```

`updated` is the time in seconds since 1970. Every other field is optional. The agent is strict: the file must be
a regular file of at most 4 KB, readings older than 15 seconds are ignored, and any value out of range or of the
wrong type is left out rather than guessed. HWiNFO, when it is running, takes precedence over the file.
