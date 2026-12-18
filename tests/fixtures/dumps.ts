export const DUMP_MFC_V2_JSON = JSON.stringify({
  Created: 'proxmark3',
  FileType: 'mfc v2',
  Card: {
    UID: 'A1B2C3D4',
    ATQA: '0004',
    SAK: '08',
  },
  blocks: {
    '0': 'A1B2C3D4000804000162796261746573',
    '1': '00000000000000000000000000000000',
    '2': '11111111111111111111111111111111',
    '3': 'FFFFFFFFFFFF78778800A0A1A2A3A4A5',
    '4': '22222222222222222222222222222222',
    '5': '33333333333333333333333333333333',
    '6': '44444444444444444444444444444444',
    '7': 'D3F7D3F7D3F778778800FFFFFFFFFFFF',
  },
  SectorKeys: {
    '0': {
      KeyA: 'FFFFFFFFFFFF',
      KeyB: 'A0A1A2A3A4A5',
      AccessConditions: '78778800',
    },
  },
})

export const DUMP_MFC_NESTED_MOCK_JSON = JSON.stringify({
  FileType: 'mfc',
  Card: {
    UID: '11223344',
    ATQA: '0004',
    SAK: '08',
  },
  blocks: {
    '0': {
      KeyA: 'FFFFFFFFFFFF',
      KeyB: 'FFFFFFFFFFFF',
      AccessBits: 'FF078069',
      blocks: [
        '11223344000804000000000000000000',
        '00000000000000000000000000000000',
        '00000000000000000000000000000000',
        'FFFFFFFFFFFFFF078069FFFFFFFFFFFF',
      ],
    },
  },
})

export const DUMP_MFU_JSON = JSON.stringify({
  Created: 'proxmark3',
  FileType: 'mfu',
  Card: {
    UID: '04112233445566',
    Type: 'NTAG213',
  },
  blocks: {
    '0': '04112233',
    '1': '44556600',
    '2': '00000000',
    '3': 'E1101200',
  },
})

export const DUMP_ICLASS_JSON = JSON.stringify({
  Created: 'proxmark3',
  FileType: 'iclass',
  Card: {
    CSN: '123456789ABCDEF0',
  },
  blocks: {
    '0': '123456789ABCDEF0',
    '1': '12FFFFFF7F1FFF3C',
  },
})

export const DUMP_T55X7_JSON = JSON.stringify({
  Created: 'proxmark3',
  FileType: 't55x7',
  blocks: {
    '0': '00148040',
    '1': 'FF80E018',
  },
})

export const DUMP_CALYPSO_14B_JSON = JSON.stringify({
  Created: 'proxmark3',
  FileType: '14b',
  Card: {
    PUPI: 'AABBCCDD',
    Type: 'Calypso',
  },
  blocks: {
    '0': '01020304',
  },
})

export const DUMP_ISO15_JSON = JSON.stringify({
  Created: 'proxmark3',
  FileType: '15',
  Card: {
    UID: 'E004010012345678',
  },
  blocks: {
    '0': 'AABBCCDD',
  },
})

export const DUMP_NDEF_JSON = JSON.stringify({
  Created: 'proxmark3',
  FileType: 'ndef',
  Card: {
    UID: '04112233445566',
  },
  records: [{ type: 'URI', value: 'https://proxmark.org' }],
})
