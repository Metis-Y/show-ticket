// UUID 专用 QR Version 3-L。字节模式，55 个数据码字和 15 个校验码字组成单块。
const SIZE = 29
const DATA_WORDS = 55
const ECC_WORDS = 15

function multiply(x, y) {
  let value = 0
  for (let bit = 7; bit >= 0; bit--) {
    value = (value << 1) ^ ((value >>> 7) * 0x11d)
    value ^= ((y >>> bit) & 1) * x
  }
  return value
}

function errorCorrection(data) {
  const divisor = new Uint8Array(ECC_WORDS)
  divisor[ECC_WORDS - 1] = 1
  let root = 1
  for (let i = 0; i < ECC_WORDS; i++) {
    for (let j = 0; j < ECC_WORDS; j++) {
      divisor[j] = multiply(divisor[j], root) ^ (divisor[j + 1] ?? 0)
    }
    root = multiply(root, 2)
  }
  const remainder = new Uint8Array(ECC_WORDS)
  for (const word of data) {
    const factor = word ^ remainder[0]
    remainder.copyWithin(0, 1)
    remainder[ECC_WORDS - 1] = 0
    for (let i = 0; i < ECC_WORDS; i++) remainder[i] ^= multiply(divisor[i], factor)
  }
  return remainder
}

function wordsFor(code) {
  if (!/^[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$/.test(code)) {
    throw new Error('二维码需要 UUID v4 核销凭证')
  }
  const bytes = new TextEncoder().encode(code)
  const bits = []
  function append(value, length) {
    for (let i = length - 1; i >= 0; i--) bits.push((value >>> i) & 1)
  }
  append(4, 4)
  append(bytes.length, 8)
  for (const byte of bytes) append(byte, 8)
  append(0, 4)
  const data = []
  for (let i = 0; i < bits.length; i += 8) {
    data.push(bits.slice(i, i + 8).reduce((word, bit) => (word << 1) | bit, 0))
  }
  for (let i = data.length, pad = 0; i < DATA_WORDS; i++, pad++) {
    data.push(pad % 2 === 0 ? 0xec : 0x11)
  }
  return [...data, ...errorCorrection(data)]
}

export function ticketQr(code) {
  const words = wordsFor(code)
  const matrix = Array.from({ length: SIZE }, () => new Int8Array(SIZE).fill(-1))
  function set(x, y, value) {
    if (x >= 0 && x < SIZE && y >= 0 && y < SIZE) matrix[y][x] = Number(value)
  }

  for (const [x, y] of [[3, 3], [SIZE - 4, 3], [3, SIZE - 4]]) {
    for (let dy = -4; dy <= 4; dy++) {
      for (let dx = -4; dx <= 4; dx++) {
        const distance = Math.max(Math.abs(dx), Math.abs(dy))
        set(x + dx, y + dy, distance !== 2 && distance !== 4)
      }
    }
  }
  for (let i = 8; i < SIZE - 8; i++) {
    set(i, 6, i % 2 === 0)
    set(6, i, i % 2 === 0)
  }
  for (let dy = -2; dy <= 2; dy++) {
    for (let dx = -2; dx <= 2; dx++) set(22 + dx, 22 + dy, Math.max(Math.abs(dx), Math.abs(dy)) !== 1)
  }

  // L 级、掩码 0 的 BCH 格式信息，左上和对角各一份。
  const formatBit = (i) => (0x77c4 >>> i) & 1
  for (let i = 0; i < 6; i++) set(8, i, formatBit(i))
  set(8, 7, formatBit(6))
  set(8, 8, formatBit(7))
  set(7, 8, formatBit(8))
  for (let i = 9; i < 15; i++) set(14 - i, 8, formatBit(i))
  for (let i = 0; i < 8; i++) set(SIZE - 1 - i, 8, formatBit(i))
  for (let i = 8; i < 15; i++) set(8, SIZE - 15 + i, formatBit(i))
  set(8, SIZE - 8, 1)

  let cursor = 0
  for (let right = SIZE - 1; right >= 1; right -= 2) {
    if (right === 6) right = 5
    const upward = ((right + 1) & 2) === 0
    for (let row = 0; row < SIZE; row++) {
      const y = upward ? SIZE - 1 - row : row
      for (let x = right; x >= right - 1; x--) {
        if (matrix[y][x] !== -1) continue
        const bit = ((words[cursor >>> 3] ?? 0) >>> (7 - (cursor & 7))) & 1
        set(x, y, bit ^ Number((x + y) % 2 === 0))
        cursor++
      }
    }
  }
  return matrix
}
