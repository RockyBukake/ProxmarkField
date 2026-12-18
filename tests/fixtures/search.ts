export const HF_SEARCH_MFC_1K = `\x1b[36m[=] Checking for known tags...\x1b[0m
│ \x1b[32m[+]\x1b[0m  UID: A1 B2 C3 D4
│ \x1b[32m[+]\x1b[0m ATQA: 00 04
├ \x1b[32m[+]\x1b[0m  SAK: 08 [2]
├ \x1b[32m[+]\x1b[0m TYPE: MIFARE Classic 1K
└ \x1b[32m[+]\x1b[0m MANUFACTURER: NXP Semiconductors
[=]   Prng detection..... weak
[=]   Magic capabilities... Gen 1a
[+] Valid ISO 14443-A tag found`

export const HF_SEARCH_MFC_4K = `[+]  UID............... DE AD BE EF
[+] ATQA............... 00 02
[+] SAK................ 18 [2]
[+] TYPE............... MIFARE Classic 4K (MF1S703xX)
[+] MANUFACTURER....... NXP Semiconductors
[=]   Prng detection..... hard`

export const HF_SEARCH_NTAG215 = `[+]  UID: 04 11 22 33 44 55 66
[+] ATQA: 00 44
[+]  SAK: 00 [2]
[+] Possible types:
[+]    NTAG 215 (504 bytes)
[+] MANUFACTURER: NXP Semiconductors
[=]   NDEF data found (URL)`

export const HF_SEARCH_DESFIRE = `[+]  UID: 04 88 77 66 55 44 33
[+] ATQA: 03 44
[+]  SAK: 20 [4]
[+] TYPE: MIFARE DESFire EV1 4K
[+] MANUFACTURER: NXP Semiconductors`

export const HF_SEARCH_CALYPSO = `[+]  PUPI: 12 34 56 78
[+] Application Data: 00 00 00 00
[+] Protocol Info: 80 71 71
[+] TYPE: Calypso / Navigo (ISO 14443-B)`

export const HF_SEARCH_14B = `[+]  PUPI: AA BB CC DD
[+] Protocol Info: 00 00 00
[+] Valid ISO 14443-B tag found`

export const HF_SEARCH_ICLASS = `[+]   CSN: 12 34 56 78 9A BC DE F0
[+]  Config: 12 FF FF FF 7F 1F FF 3C
[+] Valid iCLASS tag found`

export const HF_SEARCH_ISO15693 = `[+]  UID: E0 04 01 00 12 34 56 78
[+] TYPE: ICODE SLIX (ISO 15693)
[+] MANUFACTURER: NXP Semiconductors
[+] Valid ISO 15693 tag found`

export const HF_SEARCH_NO_TAG = `\x1b[31m[!]\x1b[0m No known/supported 13.56 MHz tags found`

export const LF_SEARCH_EM410X = `\x1b[32m[+]\x1b[0m EM 410x ID 0F0368568B
[+] EM410x ( RF/64 )
[=] -------- Possible de-scramble patterns ---------
[+] Unique TAG ID      : 0F0368568B`

export const LF_SEARCH_HID_PROX = `│ [+] [H10301  ] HID H10301 26-bit                FC: 113  CN: 12345  parity ( ok )
├ [=] found 1 matching format
└ [+] Raw: 00000000002006e22f12`

export const LF_SEARCH_INDALA = `[+] Indala (len 26)  Raw: a0000000a0002021
[+] Indala UID: 12345678`

export const LF_SEARCH_AWID = `[+] AWID - Len: 26, FC: 123, Card: 45678 - Wiegand: 260f74569e, Raw: 010e829140111111`

export const LF_SEARCH_VIKING = `[+] Viking ID: 0A1B2C3D`

export const LF_SEARCH_T5577_BLANK = `[!] No known 125/134 kHz tags found!
[+] Chipset detection: T55xx
[?] Hint: try \`lf t55xx\` commands`

export const LF_SEARCH_NO_TAG = `\x1b[31m[!]\x1b[0m No known 125/134 kHz tags found!`
