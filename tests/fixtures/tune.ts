export const HW_TUNE_OK = `\x1b[36m[=]\x1b[0m Measuring antenna characteristics, please wait...
│ [+] LF antenna: 29.84 V - 125.00 kHz
├ [+] LF antenna: 24.12 V - 134.83 kHz
├ [+] LF optimal: 31.10 V - 125.00 kHz
├ [+] Approx. Q factor (*): 8.5 by 125 kHz antenna
├ \x1b[32m[+] LF antenna is OK\x1b[0m
├ [+] HF antenna: 28.45 V - 13.56 MHz
└ \x1b[32m[+] HF antenna is OK\x1b[0m`

export const HW_TUNE_MARGINAL_AND_UNUSABLE = `[+] LF antenna: 6.50 V - 125.00 kHz
[+] LF antenna: 4.10 V - 134.00 kHz
[+] LF optimal: 6.50 V - 125.00 kHz
[!] LF antenna is MARGINAL
[+] HF antenna: 0.40 V - 13.56 MHz
[!] HF antenna is UNUSABLE`

export const HW_TUNE_HF_ONLY_NO_VERDICT = `[+] HF antenna: 22.30 V - 13.56 MHz`
