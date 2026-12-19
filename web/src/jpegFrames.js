// Extract JPEG frames from a trusted local MJPEG stream across arbitrary chunk boundaries.
export class JpegFrames {
  constructor(maxBytes = 8 * 1024 * 1024) {
    this.buffer = new Uint8Array();
    this.maxBytes = maxBytes;
  }
  push(chunk) {
    if (this.buffer.length + chunk.length > this.maxBytes) throw new Error('Cuadro MJPEG demasiado grande');
    const data = new Uint8Array(this.buffer.length + chunk.length);
    data.set(this.buffer);
    data.set(chunk, this.buffer.length);
    const frames = [];
    let start = -1, consumed = 0;
    for (let i = 0; i + 1 < data.length; i++) {
      if (start < 0 && data[i] === 0xff && data[i + 1] === 0xd8) { start = i; i++; }
      else if (start >= 0 && data[i] === 0xff && data[i + 1] === 0xd9) {
        frames.push(data.slice(start, i + 2));
        consumed = i + 2; start = -1; i++;
      }
    }
    if (start >= 0) this.buffer = data.slice(start);
    else this.buffer = data.slice(Math.max(consumed, data.length - 1));
    return frames;
  }
}
