export const AUTOPWN_COMPLETE = `\x1b[36m[=]\x1b[0m Executing autopwn on MIFARE Classic 1K
│ [+]  UID: A1 B2 C3 D4
├ [=] Sector 0 key A... FFFFFFFFFFFF (found)
├ [=] Sector 1 key A... A0A1A2A3A4A5 (found)
├ [=] Sector 2 key A... D3F7D3F7D3F7 (found)
├ [=] Sector 3 key B... FFFFFFFFFFFF (found)
├ [+] Found 32/32 sector keys
├ [+] Saved to binary file hf-mf-A1B2C3D4-dump.bin
├ [+] Saved to json file hf-mf-A1B2C3D4-dump.json
└ [+] Saved keys to hf-mf-A1B2C3D4-key.bin`

export const AUTOPWN_PARTIAL = `[=] Executing autopwn on MIFARE Classic 1K
[=] Sector 0 key A... FFFFFFFFFFFF (found)
[=] Sector 1 key B... FFFFFFFFFFFF (found)
[!] Error: darkside attack failed`

export const MFKEY32_SUCCESS = `[+] UID: A1 B2 C3 D4
[+] Sector 0 key A : FFFFFFFFFFFF
[+] Sector 1 key B : A0A1A2A3A4A5
[+] 2 | A | D3F7D3F7D3F7`

export const MFKEY32_EMPTY = `[=] Running mfkey32...
[!] No keys found`

export const NDEF_MULTI = `[+] --- NDEF Message ---
[+] Record 1:
[+]   TNF: Well Known (0x01)
[+]   Type: U (URI)
[+]   Payload: https://proxmark.org
[+] Record 2:
[+]   TNF: Well Known (0x01)
[+]   Type: T (Text)
[+]   Lang: en
[+]   Text: Proxmark Field`

export const NDEF_EMPTY = `[!] No NDEF message found`
