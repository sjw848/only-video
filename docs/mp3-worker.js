// 영상에서 꺼낸 소리를 MP3로 바꾼다. 인코더: lame.js (@breezystack/lamejs 1.2.7, LGPL-3.0, lame-LICENSE.txt)
importScripts('lame.js');
let enc, out = [];
const pcm = f => { const x = new Int16Array(f.length); for (let i = 0; i < f.length; i++) { const s = f[i] < -1 ? -1 : f[i] > 1 ? 1 : f[i]; x[i] = s < 0 ? s * 32768 : s * 32767; } return x; };
const keep = b => { if (b.length) out.push(new Uint8Array(b)); };
onmessage = e => {
  const m = e.data;
  if (m.start) enc = new lamejs.Mp3Encoder(m.start.channels, m.start.rate, m.start.kbps);
  if (m.left) {
    const l = pcm(m.left), r = m.right ? pcm(m.right) : l;
    for (let i = 0; i < l.length; i += 1152) keep(enc.encodeBuffer(l.subarray(i, i + 1152), r.subarray(i, i + 1152)));
  }
  if (m.end) { keep(enc.flush()); postMessage({ done: new Blob(out, { type: 'audio/mpeg' }) }); return; }
  postMessage({ next: true });
};
