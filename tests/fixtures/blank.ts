export const HF_14A_GEN1A = `[+]  UID: A1 B2 C3 D4
[+] ATQA: 00 04
[+]  SAK: 08
[+] TYPE: MIFARE Classic 1K
[=]   Prng detection..... weak
[=]   Magic capabilities... Gen 1a`

export const HF_14A_GEN2 = `[+]  UID: 11 22 33 44
[+] ATQA: 00 04
[+]  SAK: 08
[+] TYPE: MIFARE Classic 1K
[=]   Prng detection..... static
[=]   Magic capabilities... Gen 2 / CUID`

export const HF_14A_GEN3 = `[+]  UID: 55 66 77 88
[+] ATQA: 00 04
[+]  SAK: 08
[=]   Magic capabilities... Gen 3 (APDU)`

export const HF_14A_GEN4 = `[+]  UID: 99 AA BB CC
[+] ATQA: 00 04
[+]  SAK: 08
[=]   Magic capabilities... Gen 4 GDM`

export const HF_14A_NON_MAGIC = `[+]  UID: DE AD BE EF
[+] ATQA: 00 04
[+]  SAK: 08
[+] TYPE: MIFARE Classic 1K
[=]   Prng detection..... hard`

export const HF_14A_NO_TAG = `[!] Can't select card`

export const LF_T55XX_UNLOCKED = `[=]  Chip Type......... T55x7
[=]  Modulation........ ASK
[=]  Bit Rate.......... 5 - RF/64
[=]  Inverted.......... No
[=]  Block0............ 00148040 (auto detect)
[=]  Password Set...... No`

export const LF_T55XX_LOCKED = `[=]  Chip Type......... T55x7
[=]  Modulation........ FSK2a
[=]  Password Set...... Yes
[!]  Password protected`

export const LF_T55XX_NO_TAG = `[!] Could not detect modulation automatically. Try setting it manually with 'lf t55xx config'`
