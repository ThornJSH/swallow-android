// A pretend Gemini Live service for the emulator check. It accepts any key, looks at nothing and
// plays one scene per model, so that limits, silence and the number of pictures can be tested for real.
// Usage: node tests/fake-gemini.mjs <log file>. The app that talks to it is built only by phone-check.yml.
import {createServer} from 'node:http';
import {createHash} from 'node:crypto';
import {appendFileSync, mkdirSync, writeFileSync} from 'node:fs';

const log = process.argv[2];
const start = Date.now();
writeFileSync(log, '');
let links = 0;
const quota = 'Resource has been exhausted (e.g. check quota).';

function frame(opcode, payload) {
  const head = payload.length < 126 ? Buffer.from([0x80 | opcode, payload.length])
    : payload.length < 65536 ? Buffer.from([0x80 | opcode, 126, payload.length >> 8, payload.length & 255])
    : (() => { const b = Buffer.alloc(10); b[0] = 0x80 | opcode; b[1] = 127; b.writeBigUInt64BE(BigInt(payload.length), 2); return b; })();
  return Buffer.concat([head, payload]);
}

// `curl localhost:8099/words` lets phone-check.sh write a line between the pictures. It also counts as
// something the user said, so that the session does not end for silence unless SCENE says otherwise.
const talk = new Set();
// Scenes that wait for phone-check.sh go on at `/go`. Every line also says how much arrived so far.
let go = () => {};
// The scene `write` goes on at everything that the user writes.
let wrote = () => {};
const got = {pictures:0, sound:0};
createServer((request, response) => {
  appendFileSync(log, `${((Date.now() - start) / 1000).toFixed(1)} mark ${request.url.slice(1)} pictures=${got.pictures} sound=${got.sound}\n`);
  if (request.url === '/go') go();
  if (request.url.startsWith('/stop')) for (const say of talk) say('그만');
  else if (request.url.startsWith('/say')) for (const say of talk) say('네');
  response.end();
}).on('upgrade', (request, socket) => {
  const link = ++links;
  const accept = createHash('sha1').update(request.headers['sec-websocket-key'] + '258EAFA5-E914-47DA-95CA-C5AB0DC85B11').digest('base64');
  socket.write('HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: ' + accept + '\r\n\r\n');
  let model = '?', data = Buffer.alloc(0), parts = [], open = true, answered = () => {}, serial = 0, still = -1;
  const note = (kind, more = '') => appendFileSync(log, `${((Date.now() - start) / 1000).toFixed(1)} ${link} ${model} ${kind} ${more}\n`);
  const send = value => open && socket.write(frame(2, Buffer.from(JSON.stringify(value))));
  const pause = seconds => new Promise(resolve => setTimeout(resolve, seconds * 1000));
  function end(code, reason) {
    if (!open) return;
    note('server-close', code + ' ' + reason);
    socket.write(frame(8, Buffer.concat([Buffer.from([code >> 8, code & 255]), Buffer.from(reason)])));
    open = false;
  }
  async function ask(name, args = {}) {
    const answer = new Promise(resolve => { answered = resolve; });
    note('call', name);
    send({toolCall:{functionCalls:[{id:'f' + link + '-' + ++serial, name, args}]}});
    return answer;
  }
  const said = text => send({serverContent:{inputTranscription:{text}}});
  talk.add(said);
  // Every command that Android runs by itself, then a model that does not stop.
  async function direct() {
    const each = [['set_flashlight',{on:true}], ['change_volume',{action:'set', percent:40}], ['change_volume',{action:'up'}],
      ['set_alarm',{hour:7, minute:30}], ['set_timer',{seconds:600, label:'라면'}], ['control_media',{action:'play'}],
      ['open_connection_settings',{page:'wifi'}], ['open_connection_settings',{page:'bluetooth'}],
      ['open_dialer',{number:'051-123-4567'}], ['open_dialer',{number:'*#06#'}], ['open_directions',{destination:'부산역'}],
      // The camera asks for its own permissions the first time. That page may not be touched.
      ['open_camera',{mode:'photo'}], ['set_flashlight',{on:false}]];
    for (const [name, args] of each) {
      said('부탁해');
      await ask(name, args);
      note('did', name + ' ' + JSON.stringify(args));
      await pause(name === 'open_dialer' ? 14 : 8);
    }
    said('카메라 켜 줘');
    for (let i = 0; i < 4; i++) await ask('control_media', {action:'again'});
    note('three-failures');
    await pause(8);
    said('계속해');
    for (let i = 0; i < 31; i++) await ask('set_flashlight', {on:false});
    note('too-many');
    await pause(8);
    for (let i = 0; i < 6 && open; i++) { void ask('set_flashlight', {on:false}); await pause(1); }
    note('scene-over');
  }
  // Pressing by words and rows of steps, on the page of StepsPage.java and in Android's own settings.
  // phone-check.sh answers the phone's questions and says "그만" when it reads the notes.
  async function steps() {
    const row = (...list) => ['do_steps', {steps:list}];
    const step = (action, text, more) => ({action, ...(text && {text}), ...more});
    const tap = (text, more) => step('tap', text, more);
    // What each of these has to answer stands in phone-verdict.mjs. A word alone waits for phone-check.sh to go on.
    const each = [
      ['search', row(step('open_app', '시험 화면'), tap('검색어 입력'), step('type', '부산 날씨'), step('enter'))],
      ['search-again', row(tap('검색어 입력'), step('type', '내일'), step('enter'))],
      ['search-replaced', row(tap('검색어 입력'), step('type', '내일 날씨', {replace_all:true}), step('enter'))],
      ['hide-keyboard', row(step('back'))],
      ['same-words', ['tap_text', {text:'추가'}]],
      ['second-one', ['tap_text', {text:'추가 버튼', which:2}]],
      ['offscreen', ['tap_text', {text:'맨 아래 항목'}]],
      ['disabled', ['tap_text', {text:'흐린 버튼'}]],
      ['covered', ['tap_text', {text:'숨은 버튼'}]],
      ['missing', ['tap_text', {text:'없는 글자'}]],
      // Holding "예약 취소", the wide button in the middle of the page. It asks like a tap does.
      ['hold-no', ['long_press', {x:500, y:442}]],
      ['three-pages', row(tap('다음'), tap('다음'), tap('다음'))],
      ['wait-for', row(tap('천천히'), step('wait_for', '나왔어요'), tap('나왔어요'))],
      ['send-no', row(tap('메시지'), step('type', '안녕하세요'), step('back'), tap('전송'), tap('추가', {which:1}))],
      ['send-yes', row(tap('전송'), tap('추가', {which:1}))],
      ['enter-no', row(tap('메시지'), step('enter'))],
      ['hide-keyboard', row(step('back'))],
      ['delete-no', row(tap('정리'), tap('확인'))],
      ['delete-closed', row(tap('취소'))],
      ['cancel-no', row(tap('예약 취소'))],
      ['settings', row(step('open_app', '설정'), tap('네트워크 및 인터넷'), tap('인터넷'))],
      ['settings-back', row(step('back'), step('back'))],
      ['settings-search', row(tap('검색'), step('type', '글꼴'), tap('글꼴', {which:1}))],
      // A page of its own for what comes late: after the 5 s that a step usually waits, and beside something that never stands still.
      'ready-late',
      ['late-turning', row(tap('돌아가는 찾기'), tap('찾은 사진'))],
      ['late-growing', row(tap('쌓이는 찾기'), tap('쌓인 사진'))],
      ['never-still', row(tap('광고 켜기'), tap('없는 글자'))],
      ['beside-moving', ['tap_text', {text:'찾은 사진'}]],
      // The user says "그만" in the longer wait.
      ['stop-late', row(tap('찾은 사진'), tap('없는 글자'))],
      'ready-again',
      ['page-again', row(step('open_app', '시험 화면'))],
      ['stop', row(step('wait_for', '없는 글자'), tap('추가', {which:1}))],
      // The page is protected from here on.
      ['password', row(tap('로그인'), tap('비밀번호'), step('type', 'abcd'))],
    ];
    for (const scene of each) {
      if (typeof scene === 'string') {
        const turn = new Promise(resolve => { go = resolve; });
        note(scene);
        await turn;
        continue;
      }
      const [name, [call, args]] = scene;
      said('부탁해');
      note('begin', name);
      await ask(call, args);
      note('did', name);
      await pause(3);
    }
    note('scene-over');
  }
  // The small menu: the phone's own touches next to and under the swallow, stop, pause, mute and end.
  // phone-check.sh presses the menu and tells the scene when to go on with `/go`.
  async function menu() {
    const turn = () => new Promise(resolve => { go = resolve; });
    const touch = async (name, args, ...points) => {
      for (const [x, y] of points) note('want', x + ' ' + y);
      await ask(name, args);
    };
    note('ready');
    await turn();
    said('부탁해');
    // Every point lies where the swallow stood a moment ago.
    for (let i = 0; i < 9; i++) await touch('click', {x:200 + i * 70, y:300 + i * 11}, [200 + i * 70, 300 + i * 11]);
    said('부탁해');
    for (let i = 9; i >= 0; i--) await touch('click', {x:200 + i * 60, y:420 + i % 2 * 12}, [200 + i * 60, 420 + i % 2 * 12]);
    said('부탁해');
    await touch('double_click', {x:270, y:430}, [270, 430], [270, 430]);
    await touch('scroll', {x:340, y:440, direction:'down'}, [340, 440]);
    await touch('drag_and_drop', {start_x:400, start_y:200, end_x:460, end_y:215}, [400, 200]);
    await touch('long_press', {x:530, y:225}, [530, 225]);
    send({serverContent:{modelTurn:{parts:[{inlineData:{mimeType:'audio/pcm;rate=24000', data:Buffer.alloc(96000).toString('base64')}}]}}});
    send({usageMetadata:{totalTokenCount:300}, serverContent:{outputTranscription:{text:'다음은 무엇을 할까요?'}}});
    send({usageMetadata:{totalTokenCount:1200, thoughtsTokenCount:34}, serverContent:{turnComplete:true}});
    note('touches-over');
    await turn();
    // The user stops this from the menu. The next call belongs to the same task and must not run either.
    said('부탁해');
    void ask('do_steps', {steps:[{action:'wait_for', text:'없는 글자', seconds:15}, {action:'back'}]}).then(() => ask('go_home')).then(() => note('stopped'));
    // The menu is open each time, and this point lies under it.
    for (const [i, y] of [650, 780, 650, 780].entries()) {
      await turn();
      said('부탁해');
      void touch('click', {x:500, y}, [500, y]).then(() => note('waited-' + (i + 1)));
    }
    await turn();
    // Paused. What the model asks for waits for the user.
    void ask('go_home').then(() => note('resumed'));
    await turn();
    await ask('draw_on_screen', {points:[{x:200, y:700}, {x:800, y:700}, {x:800, y:800}, {x:200, y:800}, {x:200, y:700}]});
    note('drew');
    await turn();
    note('scene-over');
  }
  // Learning mode. The model shows a place, phone-check.sh presses like a user, and the app tells what happened.
  async function teach() {
    const turn = () => new Promise(resolve => { go = resolve; });
    note('ready');
    await turn();
    said('배우고 싶어');
    // None of these may reach the phone.
    for (const [name, args] of [['click',{x:300, y:300}], ['tap_text',{text:'추가', which:1}], ['type',{text:'안녕'}], ['press_key',{key:'enter'}], ['go_back'], ['go_home'], ['open_app',{app_name:'설정'}],
      ['set_flashlight',{on:true}], ['scroll',{x:500, y:500, direction:'down'}], ['do_steps',{steps:[{action:'tap', text:'다음'}, {action:'back'}]}]]) await ask(name, args);
    note('refused-all');
    const lessons = {add:{text:'추가', which:1, instruction:'왼쪽 추가를 눌러 보세요'}, next:{text:'다음'}, send:{text:'전송', instruction:'다 됐으면 전송을 눌러 보세요'},
      field:{text:'메시지', instruction:'메시지 칸을 눌러 보세요'}, 'send-typed':{text:'전송'}, mute:{text:'말없는 단추'}, swipe:{gesture:'swipe_up', instruction:'화면을 밀어 올려 보세요'},
      spot:{x:500, y:600}, two:{text:'추가'}, gone:{text:'앨범'}, wrong:{x:143, y:244, instruction:'앨범을 눌러 보세요'}, away:{text:'추가', which:2}, icon:{text:'YouTube', instruction:'YouTube 그림을 눌러 보세요'}};
    for (const name of (process.env.LESSONS ?? '').split(' ')) {
      await turn();
      said('네');
      if (name === 'spoken') {
        // Like the real model did: it tells the step and marks nothing.
        send({serverContent:{outputTranscription:{text:'이제 다음을 눌러 보세요.'}}});
        send({serverContent:{turnComplete:true}});
      } else if (name === 'waits') {
        // It leaves the choice to the user, in words that no list of the app knows, and says in silence that it waits.
        send({serverContent:{outputTranscription:{text:'마음에 드는 것으로 하나 정해 주세요.'}}});
        await ask('task_done');
        send({serverContent:{turnComplete:true}});
      } else await ask('point_to', {instruction:'여기를 눌러 보세요', ...lessons[name]});
      note('shown', name);
    }
    await turn();
    // The user chose in the menu that the bird presses again.
    said('추가 눌러 줘');
    await ask('tap_text', {text:'추가', which:1});
    note('helped');
    await turn();
    await ask('tap_text', {text:'추가', which:1});
    await ask('start_learning');
    note('scene-over');
  }
  // Called by name. People talk near the phone, somebody calls, the bird is pressed, and the volume button stops a task.
  async function call() {
    const turn = () => new Promise(resolve => { go = resolve; });
    // A model that has nothing to say ends its turn like this.
    const over = async () => { await ask('task_done'); send({serverContent:{turnComplete:true}}); };
    note('ready');
    await turn();
    said('홈으로 가 줘');
    await ask('go_home');
    note('began-awake');
    await over();
    await pause(25);
    note('rested');
    said('우리 이따가 홈으로 가자');
    send({serverContent:{outputTranscription:{text:'이 글은 나오면 안 돼요.'}}});
    await ask('go_home');
    send({serverContent:{turnComplete:true}});
    note('not-called');
    await turn();
    // The name comes first, the way a real transcript of one breath does.
    said('제비야');
    said(' 홈으로 가 줘');
    await ask('go_home');
    note('called');
    await over();
    await pause(25);
    note('rested-again');
    await turn();
    said('뒤로 가 줘');
    await ask('go_home');
    note('pressed');
    await turn();
    said('제비야 부탁해');
    void ask('do_steps', {steps:[{action:'wait_for', text:'없는 글자', seconds:15}, {action:'back'}]}).then(() => note('stopped'));
    await turn();
    await over();
    note('scene-over');
  }
  // Asking in writing, begun without the microphone. One of the stored ways says that nothing should be asked before sending.
  async function write() {
    const letter = () => new Promise(resolve => { wrote = resolve; });
    let next = letter();
    note('ready');
    await next;
    next = letter();
    // A real model needs longer than this to read. What comes at once was asked for before it.
    await pause(1);
    await ask('do_steps', {steps:[{action:'tap', text:'메시지'}, {action:'type', text:'안녕하세요'}, {action:'back'}, {action:'tap', text:'전송'}]});
    send({serverContent:{modelTurn:{parts:[{inlineData:{mimeType:'audio/pcm;rate=24000', data:Buffer.alloc(96000).toString('base64')}}]}}});
    send({serverContent:{outputTranscription:{text:'보내지 않았어요. 다음은 무엇을 할까요?'}}});
    send({serverContent:{turnComplete:true}});
    note('answered-in-writing');
    await next;
    next = letter();
    await pause(1);
    void ask('do_steps', {steps:[{action:'wait_for', text:'없는 글자', seconds:15}, {action:'back'}]}).then(() => note('rewritten'));
    await next;
    // The model asked for this before it could read what was just written.
    next = letter();
    await ask('go_home');
    send({serverContent:{outputTranscription:{text:'멈췄어요.'}}});
    send({serverContent:{turnComplete:true}});
    note('stopped');
    await next;
    await pause(1);
    await ask('change_ways', {action:'add', text:'사진은 앨범에서 찾기'});
    note('scene-over');
  }
  // Pages with made-up numbers in a color of their own. Every picture is kept, and phone-check.sh looks for that color.
  async function secrets() {
    const turn = () => new Promise(resolve => { go = resolve; });
    note('ready');
    for (let i = 1; ; i++) {
      await turn();
      said('부탁해');
      await ask('click', {x:500, y:700});
      note('pressed', i);
    }
  }
  async function typing() {
    await new Promise(resolve => { go = resolve; });
    for (const text of ['110-000-000000', '11000000000000', '4111 1111 1111 1111', '안녕하세요']) {
      said('부탁해');
      await ask('do_steps', {steps:[{action:'tap', text:'메시지'}, {action:'type', text, replace_all:true}]});
      await ask('type', {text});
      note('typed', text.length);
    }
    // A number in two pieces. The first is only a short number, the second would complete it.
    said('부탁해');
    await ask('do_steps', {steps:[{action:'tap', text:'메시지'}, {action:'type', text:'110000', replace_all:true}]});
    await ask('type', {text:'000000'});
    note('typed', 'pieces');
    note('scene-over');
  }
  async function count(seconds) {
    still = 0;
    await pause(seconds);
    note('still', still + ' pictures in ' + seconds + ' s');
    still = -1;
  }
  async function scene() {
    if (model === 'gemini-3.8-live') {
      if (!['caret','direct','steps','menu','private','typing','teach','call','write'].includes(process.env.SCENE)) return end(1011, quota);
    }
    send({setupComplete:{}});
    if (process.env.SCENE === 'direct') { await pause(8); return direct(); }
    if (process.env.SCENE === 'steps') { await pause(8); return steps(); }
    if (process.env.SCENE === 'menu') { await pause(8); return menu(); }
    if (process.env.SCENE === 'teach') { await pause(8); return teach(); }
    if (process.env.SCENE === 'call') { await pause(8); return call(); }
    if (process.env.SCENE === 'write') { await pause(8); return write(); }
    if (process.env.SCENE === 'private') { await pause(8); return secrets(); }
    if (process.env.SCENE === 'typing') { await pause(8); note('ready'); return typing(); }
    if (process.env.SCENE === 'caret') return;
    if (model === 'gemini-4-live') {
      await pause(8);
      await count(60);
      send({serverContent:{inputTranscription:{text:'설정 열어 줘'}}});
      await ask('open_app', {app_name:process.env.SETTINGS_NAME ?? 'Settings'});
      await pause(3);
      await ask('click', {x:300, y:560});
      note('clicked');
      await pause(4);
      // The limit runs out while the phone is still busy with the next step.
      void ask('wait', {seconds:5});
      await pause(1);
      return end(1011, quota);
    }
    await pause(5);
    send({serverContent:{outputTranscription:{text:'화면을 보고 있어요. 무엇을 할까요?'}}});
    send({serverContent:{turnComplete:true}});
    note('last-words');
    await pause(8);
    await count(60);
  }
  function message(text) {
    const {setup, toolResponse, realtimeInput} = JSON.parse(text);
    if (setup) {
      model = setup.model.replace('models/', '');
      note('setup', 'handle=' + (setup.sessionResumption?.handle ?? 'none'));
      if (process.env.SCENE === 'write') note('ways', JSON.stringify(setup.systemInstruction).includes('묻지 말고 보내기') ? 'told' : 'missing');
      void scene();
    }
    if (toolResponse) {
      note('answer', JSON.stringify(toolResponse.functionResponses.map(f => [f.id, f.name, f.response.result ?? f.response.error, f.response.places ?? f.response.pressed ?? f.response.note ?? f.response.percent ?? ''])));
      answered();
    }
    if (realtimeInput?.audio) got.sound++;
    if (realtimeInput?.audioStreamEnd) note('sound-end');
    if (realtimeInput?.video) {
      got.pictures++;
      if (process.env.SCENE === 'private') {
        const folder = log.replace('.txt', '');
        mkdirSync(folder, {recursive:true});
        writeFileSync(`${folder}/${String(got.pictures).padStart(4, '0')}.jpg`, Buffer.from(realtimeInput.video.data, 'base64'));
      }
      // A few pictures of a still screen show what made each of them due.
      if (still >= 0 && ++still <= 6) {
        const folder = log.replace('.txt', '');
        mkdirSync(folder, {recursive:true});
        writeFileSync(`${folder}/${link}-${still}.jpg`, Buffer.from(realtimeInput.video.data, 'base64'));
      }
      note('picture', Math.round(realtimeInput.video.data.length * .75 / 1024) + ' KB');
    }
    if (realtimeInput?.text) {
      note('text', realtimeInput.text.replace(/\s+/g, ' '));
      if (!realtimeInput.text.startsWith('[앱]')) wrote();
    }
  }
  socket.on('data', chunk => {
    data = Buffer.concat([data, chunk]);
    while (data.length >= 2) {
      const fin = data[0] & 0x80, opcode = data[0] & 15;
      let size = data[1] & 127, at = 2;
      if (size === 126) { if (data.length < 4) return; size = data.readUInt16BE(2); at = 4; }
      else if (size === 127) { if (data.length < 10) return; size = Number(data.readBigUInt64BE(2)); at = 10; }
      if (data.length < at + 4 + size) return;
      const mask = data.subarray(at, at + 4);
      const body = Buffer.from(data.subarray(at + 4, at + 4 + size));
      for (let i = 0; i < body.length; i++) body[i] ^= mask[i & 3];
      data = data.subarray(at + 4 + size);
      if (opcode === 8) { note('client-close'); open = false; socket.end(); return; }
      if (opcode === 9) { socket.write(frame(10, body)); continue; }
      if (opcode === 10) continue;
      parts.push(body);
      if (fin) { const text = Buffer.concat(parts).toString(); parts = []; message(text); }
    }
  });
  socket.on('error', () => {});
  socket.on('close', () => { if (open) note('gone'); open = false; });
}).listen(8099, () => appendFileSync(log, '0.0 listening\n'));
