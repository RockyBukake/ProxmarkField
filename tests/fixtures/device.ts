export const HW_VERSION_PM5_BWM = `\x1b[32m [ Proxmark3 RFID instrument ]\x1b[0m

 [ CLIENT ]
  client: Iceman/HEAD/v4.23346-227-gd596fe6b0
  compiler: GCC 14.2.0
  platform: Linux / aarch64

 [ ARM ]
  bootrom: v4.23346-227-gd596fe6b0
  OS......... v4.23346-227-gd596fe6b0
  target..... PM5_BWM
  MCU........ AT91SAM7S512

 [ Hardware ]
  Proxmark3 PM5_BWM
  FPGA....... Spartan-6 XC6SLX25
  Bluetooth.. present`

export const HW_STATUS_DISCHARGING = `[=] --- Hardware ---
[=]  Firmware................. v4.23346
[=]  Bootrom.................. v4.23346
[=]  Target................... PM5_BWM
[=]  MCU...................... AT91SAM7S512
[=]  FPGA..................... Spartan-6
[=]  Bluetooth................ present
\x1b[36m[=]  Charge.............. 78 %  3.98 V  28.5 C  discharging 145 mA, ~2 h 40 min left\x1b[0m
[=]  Capacity............ 320 / 415 mAh, health 83 %
[+] Hardware status: OK`

export const HW_STATUS_CHARGING = `[=] --- Hardware ---
[=]  Charge.............. 92 %  4.12 V  30.1 C  charging 250 mA
[=]  Capacity............ 382 / 415 mAh, health 83 %`

export const HW_STATUS_CHARGE_DONE = `[=]  Charge.............. 100 %  4.19 V  27.0 C  charge done
[=]  Capacity............ 415 / 415 mAh, health 84 %`

export const HW_STATUS_IDLE = `[=]  Charge.............. 85 %  4.04 V  26.0 C  idle
[=]  Capacity............ 352 / 415 mAh, health 83 %`

export const HW_STATUS_PRECHARGE_THERMAL = `[=]  Charge.............. 14 %  3.22 V  45.2 C  pre-charge 48 mA
[!]  Charger thermal limit active (TREG)
[=]  Capacity............ 58 / 415 mAh, health 82 %`

export const HW_STATUS_NO_BATTERY = `[=] --- Hardware ---
[=]  Firmware................. PM3 GENERIC
[=]  Bootrom.................. v4.23346
[=]  Target................... PM3 GENERIC
[=]  MCU...................... AT91SAM7S512
[=]  FPGA..................... Spartan-6
[=]  Protocol................. 4.23346
[=]  Bluetooth................ present
[+] Hardware status: OK`
