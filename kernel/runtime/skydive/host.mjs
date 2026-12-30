// Embedded host. The WebSocket, key, microphone, speaker and pixels stay in
// Android. Only JSON messages, frame metadata and validated commands cross here.
const pending = new Map(), alarms = new Map();
let hostSerial = 0, stream, session, picture;
function setTimeout(callback, ms) {
  const id = ++hostSerial;
  alarms.set(id, callback);
  alarm(id, ms);
  return {id, unref() {}};
}
function clearTimeout(timer) {
  if (timer && alarms.delete(timer.id)) cancelAlarm(timer.id);
}
class AbortController {
  signal = {aborted:false};
  abort() {
    this.signal.aborted = true;
    this.signal.cancel?.();
  }
}
const timers = {setTimeout(ms, _, {signal}) {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(resolve, ms);
    signal.cancel = () => { clearTimeout(timer); reject(Error('Cancelled')); };
  });
}};
const console = {error() {}};
function finish(error) {
  session?.stop();
  endCall(error ? error.code ?? 'FAILED' : 'FINISHED');
}
function call(_, {method, params}) {
  if (method === 'skydive_frame') return Promise.resolve(picture);
  if (method === 'skydive_key_frame' || method === 'skydive_stop') return Promise.resolve(true);
  if (method === 'skydive_open') return Promise.resolve({
    app:'phone', stream_id:randomUUID(), cursor:true, foreground:true, live_voice:true, ink:true,
  });
  const id = ++hostSerial;
  return new Promise(resolve => {
    pending.set(id, resolve);
    dispatch(id, method, JSON.stringify(params));
  });
}
async function start({task = '', ...config}) {
  stream = await openSkydive('phone', call, undefined, {sessionId:randomUUID()}, finish);
  session = geminiSession({
    config, task, send:event => sendMessage(JSON.stringify(event)), ready:activate, close:finish,
    commands:stream.receive, redirect:() => stream.redirect(), forget:() => stream.redirect({forgetPictures:true}), announce:stream.announce,
    requestFrame:captureFrame, reconnect:reopen, switched:modelSwitched, limited:limitReached, log:logAction,
    direct:(name, args) => new Promise(resolve => {
      const id = ++hostSerial;
      pending.set(id, resolve);
      runDirect(id, name, JSON.stringify(args));
    }), voice:speechGate, cue:showCue, busy:showBusy, showAwake, chirp, speaking:isSpeaking, voiced, answer:showAnswer,
  });
}
async function receiveNative({type, value, id}) {
  if (type === 'start') return start(value);
  if (type === 'alarm') {
    const fn = alarms.get(id);
    alarms.delete(id);
    fn?.();
  } else if (type === 'reply') {
    const resolve = pending.get(id);
    pending.delete(id);
    resolve?.(value);
  } else if (type === 'frame') {
    picture = {...value, mimeType:'video/avc', data:true};
    const shown = await stream.next({video:true});
    // A picture that overlaps an action is not evidence of its result.
    if (shown.unchanged) captureFrame(0);
    else session.frame({stamp:value.input_video_capture_ntp_ms, width:value.width, height:value.height});
  } else if (type === 'open') session.open();
  else if (type === 'closed') session.closed(value);
  else if (type === 'event') await session.receive(value);
  else if (type === 'declined') session.decline();
  else if (type === 'hold') session?.hold(value);
  else if (type === 'quit') session?.quit();
  else if (type === 'wake') session?.wake();
  else if (type === 'learn') session?.learn(value);
  else if (type === 'writing') session?.write(value);
  else if (type === 'letter') void session?.read(value);
  else if (type === 'lesson') void session?.did(value);
  else if (type === 'secret') session.secret();
  else if (type === 'shut') session?.shut(value);
  else if (type === 'interrupt') stream?.redirect({forgetPictures:true});
}
globalThis.pump = () => { receiveNative(JSON.parse(takeMessage())).catch(finish); };
