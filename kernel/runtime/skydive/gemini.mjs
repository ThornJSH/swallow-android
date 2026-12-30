// Gemini Live API adapter. It replaces the Skydive session layer. No account,
// key, network, microphone or device access here. Function calls become the
// desktop wire commands that commands.mjs and android.mjs already validate.
import {systemPrompt} from './prompt.mjs';
import {BadCall, directAnswer, directArguments, directCommand, directCommands} from './direct.mjs';
import {HESITATE_MS, TEACHING, asks, deed, pointPlan, pointed, teachDeclarations, teachOff, teachOn, teachRules, unmarked} from './teach.mjs';
import {AWAKE_MS, CALL, CALLED_LATE, LATE_MS, NOT_CALLED, OWED_MS, TALK_MS, nameListener} from './wake.mjs';
import {wayAnswer, wayDeclaration, wayPlan, waysOf} from './ways.mjs';
import {haltWords, stepDeclarations, stepPlan, stepProblem, stepsAnswer} from './steps.mjs';

const GRID = 1000;
// The model cannot have acted on a picture that left the phone this recently.
const SEEN_MS = 500;
const SETTLE_MS = 600;
const LAUNCH_SETTLE_MS = 1300;
// A learner waits for the next place. If the page still moves, the words on it are waited for when it is marked.
const TOUCH_SETTLE_MS = 800;
const LOOK_TIMEOUT_MS = 4000;
const HANDSHAKE_MS = 15000;
const MAX_RECONNECTS = 4;
// A connection that lasted this long was a healthy one, so a long session can hand over any number of times.
const HEALTHY_MS = 60_000;
// Limits for one request, which the model cannot talk its way around. The user's next words start a new one.
export const MAX_ACTIONS = 30, MAX_FAILURES = 3, MAX_IGNORED = 5;

const integer = description => ({type:'INTEGER', description});
const text = description => ({type:'STRING', description});
const X = 'Horizontal position on a 0-999 grid. 0 is the left edge.';
const Y = 'Vertical position on a 0-999 grid. 0 is the top edge.';

function declare(name, description, properties = {}, required = Object.keys(properties)) {
  const parameters = Object.keys(properties).length ? {parameters:{type:'OBJECT', properties, required}} : {};
  // The next action depends on the screen after this one, so the model waits.
  return {name, description, behavior:'BLOCKING', ...parameters};
}

const keyNames = ['enter','tab','backspace','delete','left','right','up','down','home','end',
  'select_all','copy','cut','paste','undo','redo'];

export const functionDeclarations = [
  ...stepDeclarations.map(({name, description, parameters, required}) => declare(name, description, parameters, required)),
  declare('click', 'Tap once at a point on the phone screen, for a target without words.', {x:integer(X), y:integer(Y)}),
  declare('double_click', 'Double tap at a point.', {x:integer(X), y:integer(Y)}),
  declare('long_press', 'Press and hold a point for about half a second, for example to open a context menu.',
    {x:integer(X), y:integer(Y)}),
  declare('drag_and_drop', 'Hold an item and drag it to another point. For moving through a page use scroll instead.',
    {start_x:integer(X), start_y:integer(Y), end_x:integer(X), end_y:integer(Y)}),
  declare('scroll', 'Swipe the content under a point. "down" reveals what is further down, "right" what is further right.',
    {x:integer(X), y:integer(Y), direction:{type:'STRING', enum:['up','down','left','right']},
      amount:{type:'STRING', enum:['small','medium','large'], description:'Default medium.'}}, ['x','y','direction']),
  declare('type', 'Insert text at the cursor of the focused text field. Tap the field first. Never use it for passwords or codes.',
    {text:text('The exact text to insert.'),
      replace_all:{type:'BOOLEAN', description:'True only when the field already has text that must be replaced.'}}, ['text']),
  declare('press_key', 'Press an editing key in the focused text field. "enter" submits a search or moves to the next field.',
    {key:{type:'STRING', enum:keyNames}}),
  declare('go_back', 'Press the Android Back button.'),
  declare('go_home', 'Go to the home screen.'),
  declare('show_all_apps', 'Open the list of all installed apps.'),
  declare('open_app', 'Open an installed app by the name shown under its icon.',
    {app_name:text('App name as shown on the phone, for example 카카오톡 or 설정.')}),
  declare('wait', 'Wait for the screen to finish loading, then look again.', {seconds:integer('1 to 5.')}),
  declare('look', 'Get a new picture of the current screen.'),
  declare('show_message', 'Show a short text to the user on top of the screen. It is not typed into any app.',
    {text:text('The text to show.')}),
  declare('draw_on_screen', 'Draw a line over the screen to point something out. It does not touch the app.',
    {points:{type:'ARRAY', description:'2 to 60 points in drawing order. Close a circle by repeating the first point.',
      items:{type:'OBJECT', properties:{x:integer(X), y:integer(Y)}, required:['x','y']}},
      color:{type:'STRING', enum:['red','orange','yellow','green','blue','purple','pink']}}, ['points']),
  declare('clear_drawings', 'Remove everything drawn over the screen.'),
  ...directCommands.map(({name, description, parameters, required}) => declare(name, description, parameters, required)),
  ...teachDeclarations.map(({name, description, parameters, required}) => declare(name, description, parameters, required)),
  declare(wayDeclaration.name, wayDeclaration.description, wayDeclaration.parameters, wayDeclaration.required),
  declare('end_session', 'Stop screen sharing and end the session. Use it only when the user asks to finish.'),
];

// How the model chooses silence. The answer to it asks for silence too.
export const doneDeclaration = {
  name:'task_done', behavior:'NON_BLOCKING',
  description:'Everything the user asked for is done, they can see it, and nothing needs to be said. While they learn, also when it is their turn to press. Also when what you heard was not meant for you. ' +
    'Not when something is left that only the user can choose or do: say in one sentence what you need instead. Call it instead of speaking. What you say after it is not heard, so say first what the user has to know.',
};

// One message fits gemini-3.8-live, gemini-4-live and gemini-live-1: with no thinking level set, all three
// take BLOCKING functions and SILENT answers. History settings and model turns are not sent, because Live 1 refuses them.
// Optional fields a model may refuse are left out one step at a time.
export function setupMessage({model, voice = 'Kore', replies = 'needed', teach = false, byName = false, ways = []}, {handle, fallback = 0} = {}) {
  // Being called by name asks for one more optional field, and that one goes first.
  const less = byName ? fallback - 1 : fallback;
  if (typeof model !== 'string' || !/^[a-z0-9][a-z0-9.\-]{2,80}$/.test(model)) throw Error('Invalid Gemini model');
  return {setup:{
    model:'models/' + model,
    generationConfig:{
      responseModalities:['AUDIO'],
      // Small labels are unreadable at the default token budget for a video frame.
      ...(less < 2 && {mediaResolution:'MEDIA_RESOLUTION_HIGH'}),
      speechConfig:{voiceConfig:{prebuiltVoiceConfig:{voiceName:voice}}},
    },
    systemInstruction:{parts:[{text:systemPrompt(replies, teach, byName, ways)}]},
    tools:[{functionDeclarations:[...functionDeclarations, less > 0 ? {...doneDeclaration, behavior:'BLOCKING'} : doneDeclaration]}],
    realtimeInputConfig:{automaticActivityDetection:{silenceDurationMs:700}},
    // Without compression a session with video ends after about two minutes.
    contextWindowCompression:{triggerTokens:40000, slidingWindow:{targetTokens:20000}},
    sessionResumption:handle ? {handle} : {},
    outputAudioTranscription:{},
    // The name is a word that a transcript easily gets wrong. Some models may not use these hints.
    inputAudioTranscription:byName && !fallback ? {languageCodes:['ko-KR','en-US'], customVocabulary:[CALL]} : {},
  }};
}

function grid(value, size) {
  const number = typeof value === 'string' && value.trim() ? Number(value) : value;
  if (typeof number !== 'number' || !Number.isFinite(number) || number < 0 || number > GRID)
    throw new BadCall('Coordinates must be integers from 0 to 999.');
  return Math.min(size - 1, Math.floor(number / GRID * size));
}

function words(value, name) {
  if (typeof value !== 'string' || !value.trim() || value.length > 8192) throw new BadCall(name + ' must be a non-empty string.');
  return value;
}

const move = ({x, y}) => ({type:'computer.move', x:{absolute:x}, y:{absolute:y}});
const click = button => ({type:'computer.click', button});
const press = key => ({type:'computer.press', key});
const hotkeys = new Set(['select_all','copy','cut','paste','undo','redo']);

// Turn one function call into complete commands on the given picture. `aimed`
// marks coordinates, which are only valid on a picture the model has seen.
export function planCall(name, args, frame) {
  const {width, height} = frame;
  const at = (x, y) => ({x:grid(x, width), y:grid(y, height)});
  args ??= {};
  switch (name) {
    case 'click': return {aimed:true, commands:[move(at(args.x, args.y)), click('left')]};
    case 'double_click': return {aimed:true, commands:[move(at(args.x, args.y)), click('left'), click('left')]};
    case 'long_press': return {aimed:true, commands:[move(at(args.x, args.y)), click('right')]};
    case 'drag_and_drop': {
      const from = at(args.start_x, args.start_y), to = at(args.end_x, args.end_y);
      if (from.x === to.x && from.y === to.y) throw new BadCall('Start and end are the same point.');
      const path = [];
      for (let i = 1; i <= 8; i++) path.push(move({
        x:Math.round(from.x + (to.x - from.x) * i / 8), y:Math.round(from.y + (to.y - from.y) * i / 8)}));
      // Android picks an item up only after a long press.
      return {aimed:true, commands:[move(from), {type:'computer.drag', button:'left'},
        {type:'computer.sleep', ms:650}, ...path, {type:'computer.release', button:'left'}]};
    }
    case 'scroll': {
      const part = {small:.2, medium:.4, large:.65}[args.amount ?? 'medium'];
      const sign = {down:[0,-1], up:[0,1], right:[-1,0], left:[1,0]}[args.direction];
      if (!part || !sign) throw new BadCall('Unknown scroll direction or amount.');
      return {aimed:true, commands:[move(at(args.x, args.y)), {type:'computer.scroll',
        dx:sign[0] * Math.round(width * part) || 0, dy:sign[1] * Math.round(height * part) || 0}]};
    }
    case 'type': {
      const insert = {type:'computer.text', text:words(args.text, 'text')};
      return {commands:args.replace_all === true ? [{type:'computer.hotkey', name:'select_all'}, insert] : [insert]};
    }
    case 'press_key':
      if (!keyNames.includes(args.key)) throw new BadCall('Unknown key.');
      return {commands:[hotkeys.has(args.key) ? {type:'computer.hotkey', name:args.key} : press(args.key === 'delete' ? 'forward_delete' : args.key)]};
    case 'go_back': return {commands:[press('back')]};
    case 'go_home': return {commands:[press('global_home')], settle:LAUNCH_SETTLE_MS};
    case 'show_all_apps': return {commands:[{type:'computer.hotkey', name:'spotlight'}], settle:LAUNCH_SETTLE_MS};
    case 'open_app': return {commands:[{type:'computer.open_app', name:words(args.app_name, 'app_name').trim().slice(0, 80)}],
      settle:LAUNCH_SETTLE_MS, skipped:'No single installed app matches that name. Use show_all_apps to look for it.'};
    case 'wait': {
      const seconds = Number(args.seconds ?? 1);
      if (!Number.isFinite(seconds)) throw new BadCall('seconds must be a number.');
      return {settle:Math.min(5, Math.max(1, seconds)) * 1000};
    }
    case 'look': return {settle:0};
    case 'show_message': return {passive:true, commands:[{type:'computer.label', text:words(args.text, 'text').slice(0, 300)}]};
    case 'draw_on_screen': {
      if (!Array.isArray(args.points) || args.points.length < 2 || args.points.length > 200)
        throw new BadCall('points must hold 2 to 60 points.');
      const points = args.points.map(p => { const {x, y} = at(p?.x, p?.y); return x + ',' + y; });
      return {aimed:true, passive:true, commands:[{type:'computer.ink', tool:'pen', points, size:Math.max(4, Math.round(width / 90)),
        color:typeof args.color === 'string' && /^[a-z]{1,16}$/.test(args.color) ? args.color : 'red'}]};
    }
    case 'task_done': return {done:true};
    case 'clear_drawings': return {passive:true, commands:[{type:'computer.annotations.clear'}]};
    case 'end_session': return {end:true};
  }
  throw new BadCall('Unknown function.');
}

// Keep the last sentences so a long answer still fits the caption.
export function captionTail(value, limit = 90) {
  const line = value.replace(/\s+/g, ' ').trim();
  if (line.length <= limit) return line;
  const tail = line.slice(-limit);
  const start = /[.!?。]\s/.exec(tail);
  return start && start.index < limit - 12 ? tail.slice(start.index + 2) : '…' + tail;
}

// The model did something, then stopped without a word and without task_done. After this long it is asked once why.
const SILENT_MS = 3000;
export const SILENT = '[앱] 동작을 한 뒤 아무 말 없이 멈췄습니다. 부탁받은 일이 화면에서 다 되었으면 task_done을 호출하세요. ' +
  '남았으면 이어서 하고, 사용자가 정하거나 해 주어야 하면 무엇이 필요한지 한 문장으로 물어보세요.';
// An action that the model asked for before it could read what the user just wrote arrives at the latest this long after it.
const CROSSED_MS = 500;
/** The most of an answer that is shown in writing. */
const ANSWER_MAX = 1500;
// How long silence is kept after task_done.
const HOLD_MS = 1500;

// What the user hears is the choice of the model: it speaks, or it calls task_done and stays silent. The words of a
// sentence are never judged here. Only what still arrives after task_done is dropped.
export function speechPolicy({replies = 'needed', byName = false, voice, cue, forget}) {
  const quiet = replies !== 'always';
  let acted = 0, failed = false, done = false, holding = false, spoke = false, spoken = false, cued = false, last, mood = 'idle';

  // What the swallow shows: idle, listening, thinking, asking or done.
  function feel(next) { if (mood !== next) cue(mood = next); }
  function release() {
    if (!holding) return;
    holding = false;
    voice('play');
  }
  function drop() {
    voice('drop');
    spoke = false;
    return 'dropped';
  }
  function finish() {
    // Silence can also mean that something was not meant for it, and then there is nothing to be glad about.
    if (quiet && !cued && !failed && !spoken && (acted > 0 || done && !byName)) { cued = true; feel('done'); }
  }
  function clear() {
    clearTimeout(last);
    release();
    acted = 0; failed = done = spoke = spoken = cued = false;
  }
  return {
    get holding() { return holding; },
    get done() { return done; },
    /** It acted since the user or the app spoke last, and then said nothing and did not call it done. */
    get mute() { return (acted > 0 || failed) && !spoken && !done; },
    heard() {
      if (done) clear();
      if (mood !== 'thinking') feel('listening');
    },
    // Before the results of a group of calls go to the model. `tell`: one of them has to be said. `silent`: task_done
    // means silence even where every report is spoken, because the app asked and the user did not.
    answered({worked, errors, finished, tell, silent}) {
      acted += worked;
      failed = errors > 0;
      done = finished && !failed;
      if (!done || tell || !quiet && !silent) return release();
      finish();
      if (!holding) { holding = true; spoke = false; voice('hold'); }
      // A silent answer may never be followed by a finished turn. The next sentence is a new one.
      clearTimeout(last);
      last = setTimeout(() => { if (spoke) { drop(); forget(); } clear(); }, HOLD_MS);
    },
    sound() { if (holding) spoke = true; else spoken = true; },
    // The end of what the model said. `line` is the transcript.
    judge(line, complete) {
      if (holding && complete && (spoke || line.trim())) return drop();
    },
    // The model finished its turn and no action is left.
    settle(line) {
      finish();
      if (asks(line)) feel('asking');
      else if (!cued) feel('idle');
      clear();
    },
    // The app is about to tell the model something, and the answer to that is new.
    fresh() { if (done) clear(); },
    reset() { spoke = false; clear(); feel('idle'); },
    // It moved on to the next action. After task_done nothing it said on the way is needed.
    acting(quietly) {
      if (!quietly) feel('thinking');
      if (holding && spoke) return drop();
    },
  };
}

function failure(category) {
  const error = Error('Gemini session ended' + (category ? ' (' + category + ')' : ''));
  const code = {key:'GEMINI_KEY', limit:'GEMINI_LIMIT', model:'GEMINI_MODEL', billing:'GEMINI_BILLING', spent:'GEMINI_SPENT',
    loop:'GEMINI_LOOP'}[category];
  if (code) error.code = code;
  return error;
}

// Counts what the model does for one request. `kind` is '' while it may go on.
export function requestLimits(stopped) {
  let actions = 0, failures = 0, ignored = 0, kind = '';
  function stop(why) { if (!kind) stopped(kind = why); }
  return {
    get kind() { return kind; },
    words() { actions = failures = ignored = 0; kind = ''; },
    allows(name) {
      if (name === 'end_session' || name === 'task_done') return true;
      // Its steps are counted one by one.
      if (name === 'do_steps') return !kind;
      if (!kind && ++actions > MAX_ACTIONS) stop('actions');
      return !kind;
    },
    // Looking around proves nothing. Only an action that worked ends a row of failures.
    result(name, code) {
      if (['stopped','paused','order','private','teaching'].includes(code) || name === 'do_steps' && code !== 'invalid') return;
      if (code !== 'ok') { if (++failures >= MAX_FAILURES) stop('failures'); }
      else if (!['look','wait','show_message'].includes(name)) failures = 0;
    },
    /** True when the model keeps calling although it was told to stop. */
    deaf() { return ++ignored >= MAX_IGNORED; },
  };
}
// What the model may still use while the user learns. Nothing here touches an app.
const LEARNING = new Set(['point_to','change_ways','look','wait','show_message','draw_on_screen','clear_drawings','task_done','end_session']);
const QUIT = 'Stopped by the user with a button on the phone. Do not go on with it. Call no function until they ask for something again.';
const REWRITTEN = 'Not done, because the user has just written something new, which comes next. Follow that. Go on with this only if it still fits.';
const PRIVATE = 'A bank app, a password or the number of an account, a card or a person is on the screen. This app stays away from that: no picture, no sound and no touch until it is gone. ' +
  'Tell the user in one short sentence that you leave this page to them and go on when they leave it. Never say what the page may hold. Call no function.';
const SECRET = 'Not typed. It looks like the number of an account, a card or a person, and this app never types those, not in pieces either. Ask the user to type it. Do not repeat the number.';
const PAUSED = 'The user paused here and has now resumed. The screen may be different. Look at the new picture and go on with the same request from there.';
const LIMIT_ANSWER = {
  actions:`Not executed. The limit of ${MAX_ACTIONS} actions for one request is reached. Stop now. Tell the user in one sentence how far you got and ask whether to go on. Call no function until they answer.`,
  failures:`Stopped after ${MAX_FAILURES} failures in a row. Do not try again. Tell the user in one sentence what did not work and ask what to do. Call no function until they answer.`,
};

export function geminiSession({config, task = '', send, ready, close, commands, redirect, announce,
    requestFrame, reconnect, forget = () => {}, switched = () => {}, direct = async () => ({code:'failed'}), limited = () => {}, log = () => {}, voice = () => {}, cue = () => {}, busy:showBusy = () => {},
    showAwake = () => {}, answer = () => {}, chirp = () => {}, speaking = () => false, voiced = () => false, now = Date.now}) {
  let started = false, connected = false, ended = false, fallback = 0, leaving = false;
  let handle, timeout, link = 0, reconnects = 0, batch = 0, serial = 0;
  // Models that take over, once each and in this order, when a usage limit runs out.
  const spares = [...config.spares ?? []].filter(name => name !== config.model);
  let model = config.model, fresh = false, connectedOnce = false;
  let running, stepping, dropped = false, unsaved = false, declined = false, caption = '', captionAt = 0;
  const frames = [], queue = [], waiters = new Set();
  const policy = speechPolicy({replies:config.replies, byName:Boolean(config.byName) && !task, voice, cue,
    forget:() => { caption = ''; }});
  // While the menu of the phone is open or the user paused, nothing new begins.
  let held = false, paused = false, quitting = false;
  // Something private is on the screen.
  let hidden = false, secretive = false;
  const resting = new Set();
  // Learning mode. Android decides about it, this only follows. `taught` is what the instructions of this conversation say.
  let teach = Boolean(config.teach), taught = teach, asked = false;
  let lesson, hesitate;
  // Without a mark a lesson goes on too. `loose`: a change of the page after a touch is told once. `owed`: the user did
  // something and the model has not answered it. `chased`: it heard that nothing is marked, and does not hear it again
  // until the user did something.
  let loose = false, owed = false, chased = false, talked = false;
  // The model stopped without a word. `prodded`: it was asked about it since the user spoke.
  let mute, prodded = false;
  // `unanswered`: the user spoke and the model has not said or done anything since. A turn that ends now is an older one.
  let unanswered = false;
  const notes = [];
  // Asking in writing. The microphone and the voice are off then, so nobody has to call, and answers are shown whole.
  // `letters` wait until what they interrupt has been answered. `lettered`: when the last one left.
  let writing = Boolean(config.writing), reading = 0, lettered = -Infinity;
  const letters = [];
  // The ways the user wrote down, and those that the instructions of this conversation began with.
  let ways = waysOf(config.ways), given = ways;
  const limits = requestLimits(kind => { limited(kind); cue('asking'); });
  // Called by name. While it is asleep the sound still goes to the service, but nothing that comes back is done or heard.
  // A task without a voice has nobody who could call.
  const byName = Boolean(config.byName) && !task;
  const name = nameListener(now);
  // How many optional fields can be left out, see setupMessage.
  const optional = byName ? 3 : 2;
  // `awakeAt`: it was called, did something or said something. `asking`: it asked, and nobody has answered yet.
  let asleep = false, awakeAt = now(), asking = false, dozing;
  // The next move is the model's.
  let owing = false;
  // What came while nobody had called: the calls wait for their refusal, and the words for the name that may still arrive.
  let early = [], murmur = '', murmured = false, lapse;
  let linkedAt = 0;

  function busy(value) {
    owing = value;
    showBusy(value);
  }
  function stir() { awakeAt = now(); }
  /** Looks once a second whether it can stop listening. */
  function drowse() {
    clearTimeout(dozing);
    if (!byName || asleep || ended) return;
    dozing = setTimeout(() => {
      // In the middle of something, or while it is the user's turn, the time does not run.
      if (running || queue.length || held || hidden || lesson || asking || writing || speaking()) stir();
      // Talk that the model still thinks about may be a request, and so may a sentence that is not over yet, whose
      // words only come at its end. But talk alone never keeps it awake.
      else {
        const quiet = now() - awakeAt - AWAKE_MS;
        if (quiet >= 0 && !(owing && quiet < OWED_MS) && !(quiet < TALK_MS && voiced())) return sleep();
      }
      drowse();
    }, 1000);
    dozing.unref?.();
  }
  function sleep() {
    asleep = true;
    name.end();
    clearTimeout(mute);
    caption = '';
    policy.reset();
    voice('sleep');
    showAwake(false);
    log('rest', 'ok', 0);
  }
  /** `how` is 'name' or 'press'. `words` belong to the message that had the name in it. */
  function wake(how = 'press', words) {
    if (!byName || ended) return;
    stir();
    if (!asleep) return;
    // Somebody who presses the bird has not spoken yet, so whatever is there answers other people.
    if (how === 'press') { murmur = ''; murmured = false; voice('forget'); }
    asleep = false;
    clearTimeout(lapse);
    showAwake(true);
    log('called', how, 0);
    drowse();
    if (words) void speech(words);
    // The answer can be older than the name. It is only words, and those of an earlier turn were dropped at its end.
    voice('wake');
    if (murmur) void speech({outputTranscription:{text:murmur}});
    if (murmured) void speech({turnComplete:true});
    murmur = '';
    murmured = false;
    refuse(how === 'name' ? CALLED_LATE : NOT_CALLED);
  }
  /** Nothing that was asked for before the name is ever done, also when the name arrives a moment later. */
  function refuse(why) {
    const calls = early.filter(call => call.link === link);
    early = [];
    if (!calls.length || !connected) return;
    for (const call of calls) if (call.name !== 'task_done') log(functionDeclarations.some(f => f.name === call.name) ? call.name : 'unknown', 'uncalled', 0);
    unsaved = true;
    if (why === CALLED_LATE) busy(true);
    send({toolResponse:{functionResponses:calls.map(({id, name}) => ({id, name,
      response:name === 'task_done' ? {result:'ok', scheduling:'SILENT'} : {error:why}}))}});
  }
  /** What comes while nobody has called. It waits a moment, because the name can come after the answer to it. */
  function overhear({interrupted, inputTranscription, outputTranscription, turnComplete}) {
    if (interrupted) { murmur = ''; murmured = false; }
    if (outputTranscription?.text) murmur = (murmur + outputTranscription.text).slice(-2000);
    if (!turnComplete) return;
    const words = name.end();
    if (words === 'near') log('called', 'near', 0);
    // The words of this turn are here and nobody called in them, so whoever calls next means something else.
    if (words) { murmur = ''; voice('forget'); }
    else { murmured = true; expire(); }
  }
  function expire() {
    clearTimeout(lapse);
    lapse = setTimeout(() => {
      if (!asleep || ended) return;
      refuse(NOT_CALLED);
      if (murmured) { murmur = ''; murmured = false; voice('forget'); }
      // A connection that waits for its handover can go now.
      if (leaving && connected && handle && !unsaved && !running && !queue.length) restart();
    }, LATE_MS);
    lapse.unref?.();
  }

  function deadline(ms = HANDSHAKE_MS) {
    clearTimeout(timeout);
    timeout = setTimeout(() => finish(Error('Gemini handshake timed out')), ms);
    timeout.unref?.();
  }
  function stop() {
    ended = true;
    connected = false;
    clearTimeout(timeout);
    clearTimeout(mute);
    clearTimeout(dozing);
    clearTimeout(lapse);
    forgetLesson();
    queue.length = 0;
    for (const waiter of [...waiters]) waiter(false);
    free();
  }
  function finish(error) {
    if (ended) return;
    stop();
    close(error);
  }

  // A new socket is ready. Resume with the latest handle, if there is one.
  function open() {
    if (ended) return;
    link++;
    connected = false;
    deadline();
    // A saved conversation keeps the instructions it began with. It was told about a change.
    if (!handle) { taught = teach; given = ways; }
    early = [];
    send(setupMessage({...config, model, teach:taught, byName, ways:given}, {handle, fallback}));
  }
  /** The user or the service stopped what is running. A step that still waits on the phone must not press later. */
  function halt() {
    for (const call of running.calls) call.stopped = true;
    redirect();
    if (stepping) void direct('stop_steps', {});
  }
  function free() {
    held = false;
    for (const go of [...resting]) go();
    resting.clear();
  }
  const rest = () => held ? new Promise(resolve => resting.add(resolve)) : undefined;
  /** `on` holds back the next action. `pause` also breaks off the current one, which the model hears about later. */
  function hold({on = false, pause = false}) {
    if (ended) return;
    if (pause && !paused) {
      caption = '';
      policy.reset();
      for (const group of [running, ...queue]) for (const call of group?.calls ?? []) call.paused = true;
      if (running) halt();
    }
    // Whoever goes on after a pause pressed for it.
    if (paused && !pause) wake();
    paused = pause;
    held = on || pause;
    if (pause) { forgetLesson(); busy(false); }
    if (held) return;
    free();
    mend();
    tell();
  }
  function shut(value) {
    if (ended) return;
    hidden = value;
    frames.length = 0;
    if (hidden) for (const waiter of [...waiters]) waiter(false);
    else requestFrame(SETTLE_MS);
  }
  /** Something the app itself has to say. It waits until the model is done with what it asked for. */
  function tell(text) {
    // The user pressed or touched something, and what the model says about it has to be heard.
    if (text) { notes.push(text); wake(); }
    if (ended || !started || !connected || held || running || queue.length) return;
    if (notes.length) {
      policy.fresh();
      expect();
      send({realtimeInput:{text:notes.splice(0).join('\n')}});
    }
    if (letters.length && !reading) void post();
  }
  /** The user asks in writing from now on, or speaks again. */
  function write(value) {
    if (ended) return;
    writing = value;
    stir();
    drowse();
  }
  /** Something the user wrote. It is the same as words that were heard: what was going on stops, and a new request begins. */
  function read(text) {
    // Only the app itself may speak as the app.
    const letter = typeof text === 'string' ? text.replace(/\[\s*앱\s*\]/g, '앱').trim().slice(0, 8192) : '';
    if (ended || !letter) return;
    wake();
    stir();
    limits.words();
    clearTimeout(mute);
    prodded = asking = quitting = owed = chased = talked = false;
    unanswered = true;
    caption = '';
    policy.reset();
    policy.heard();
    if (lesson) lesson.talk = now();
    letters.push(letter);
    for (const group of [running, ...queue]) for (const call of group?.calls ?? []) call.stopped = call.rewritten = true;
    if (running) halt();
    busy(true);
    tell();
  }
  /** The picture leaves before the words about it, because the screen may have changed while they were written. */
  async function post() {
    reading++;
    await look(0);
    reading--;
    if (ended || !letters.length) return;
    // Something came between, and tell() is called again after it.
    if (!connected || held || running || queue.length) return;
    unanswered = true;
    busy(true);
    lettered = now();
    send({realtimeInput:{text:letters.splice(0).join('\n')}});
  }
  /** Android turned learning mode on or off. */
  function learn(value) {
    if (ended || teach === value) return;
    teach = value;
    forgetLesson();
    if (!started || asked && value) return;
    caption = '';
    policy.reset();
    if (value) for (const group of [running, ...queue]) for (const call of group?.calls ?? []) call.stopped = call.learning = true;
    if (value && running) halt();
    tell(value ? teachOn : teachOff);
  }
  /** The model has the next move. While a place is marked it is the user's, whatever the model still says about it. */
  function expect() { busy(!lesson); }
  /** The model acted and stopped without a word. It decides itself whether something is left, but it has to look. */
  function prod() {
    if (teach || prodded) return;
    mute = setTimeout(() => {
      if (ended || teach || held || hidden || quitting || running || queue.length) return;
      prodded = true;
      log('silent_stop', 'ok', 0);
      tell(SILENT);
    }, SILENT_MS);
    mute.unref?.();
  }
  function forgetLesson() {
    clearTimeout(hesitate);
    hesitate = lesson = undefined;
    loose = owed = false;
  }
  /** A place is marked. If nothing happens for a while, it is explained once more, and only once. */
  function watch() {
    clearTimeout(hesitate);
    const left = () => lesson.talk + HESITATE_MS - now();
    hesitate = setTimeout(() => {
      if (!lesson || ended) return;
      if (left() > 0 || held || running || queue.length) return watch();
      hesitate = undefined;
      void direct('teach_nudge', {});
      tell(deed('slow'));
    }, Math.max(1000, left()));
    hesitate.unref?.();
  }
  /** What the user did where the place was marked. The new picture leaves before the words about it. */
  async function did(kind) {
    if (ended || !lesson && !loose) return;
    const mine = lesson;
    if (!mine) kind = 'moved';
    limits.words();
    log('user_touch', kind, 0);
    if (kind === 'beside' || kind === 'other') mine.talk = now();
    else forgetLesson();
    if (kind === 'beside') return tell(deed(kind));
    frames.length = 0;
    const shown = await look(TOUCH_SETTLE_MS);
    // Meanwhile the user may have gone on, or the model marked the next place.
    if (ended || lesson && lesson !== mine) return;
    chased = false;
    owed = !lesson && mine !== undefined;
    tell(deed(kind, shown ? '' : unseen()));
  }
  /** The model said its sentence and marked nothing. It hears that once, and decides alone whether something is missing. */
  function follow(said) {
    if (!teach || lesson || ended || held || hidden || quitting || !talked && !owed) return;
    if (!loose) {
      loose = true;
      void direct('teach_await', {});
    }
    if (chased || asks(said)) return;
    chased = true;
    owed = false;
    tell(deed('unmarked'));
  }
  /** The user pressed "stop" in the menu. What the model asks for before they speak again is not done either. */
  function quit() {
    if (ended) return;
    quitting = true;
    unanswered = asking = false;
    stir();
    busy(false);
    forgetLesson();
    notes.length = letters.length = 0;
    caption = '';
    policy.reset();
    for (const group of [running, ...queue]) for (const call of group?.calls ?? []) call.stopped = call.quit = true;
    if (running) halt();
  }
  /** The connection was lost in the middle of an action. */
  function mend() {
    if (!dropped || !connected || held) return;
    dropped = false;
    wake();
    busy(true);
    send({realtimeInput:{text:'(연결이 잠시 끊겼다가 이어졌습니다. 마지막 동작이 되었는지 새 화면에서 확인하고 이어서 진행하세요.)'}});
  }
  function restart() {
    if (linkedAt && now() - linkedAt >= HEALTHY_MS) reconnects = 0;
    linkedAt = 0;
    if (reconnects++ >= MAX_RECONNECTS) return finish(failure());
    leaving = false;
    connected = false;
    policy.reset();
    // The saved state is older than an answer sent after it.
    // Nobody waits for the answer to a call that was only refused because nobody had called.
    dropped ||= unsaved && !asleep;
    unsaved = false;
    deadline();
    reconnect();
  }
  // Another model starts without this conversation, because a saved state belongs to one model.
  // What was going on is dropped and never sent again, since it may already have happened.
  function swap() {
    if (!spares.length) return finish(failure(model === config.model ? 'limit' : 'spent'));
    if (started && task && batch) return finish(failure('limit'));
    model = spares.shift();
    handle = undefined;
    fallback = reconnects = 0;
    leaving = dropped = unsaved = unanswered = asking = false;
    early = [];
    stir();
    // What the user said is gone with the old model, and they are told so.
    busy(false);
    queue.length = 0;
    notes.length = letters.length = 0;
    forgetLesson();
    if (running) {
      running.dropped = true;
      for (const call of running.calls) call.cancelled = true;
      halt();
    }
    for (const waiter of [...waiters]) waiter(false);
    caption = '';
    policy.reset();
    fresh = started;
    connectedOnce = false;
    switched(model, started);
    deadline();
    reconnect();
  }
  function closed({category = ''} = {}) {
    if (ended) return;
    connected = false;
    if (category === 'limit') return swap();
    // A model that took over may not be open to this key. Try the next one.
    if (model !== config.model && !connectedOnce && (category === 'model' || category === 'invalid' && fallback >= optional)) return swap();
    if (category === 'key' || category === 'model' || category === 'billing') return finish(failure(category));
    if (!started || fresh) {
      // An older or newer model can refuse an optional field. Try again without it.
      if (category === 'invalid' && fallback < optional) { fallback++; return restart(); }
      return finish(failure(category));
    }
    if (!handle) return finish(failure(category));
    restart();
  }

  // Only pictures that Android accepted for input reach this list.
  function frame({stamp, width, height}) {
    if (ended) return;
    frames.push({stamp, width, height, at:now(), seen:false});
    if (frames.length > 16) frames.shift();
    for (const waiter of [...waiters]) waiter(true, stamp);
  }
  // Wait for a picture taken after the interface had time to react.
  function look(delay) {
    if (hidden) return Promise.resolve(false);
    const since = now() + delay;
    requestFrame(delay);
    return new Promise(resolve => {
      let timer = setTimeout(late, delay + LOOK_TIMEOUT_MS);
      timer.unref?.();
      // No picture leaves the phone while it is held.
      function late() { if (held && !ended) timer = setTimeout(late, LOOK_TIMEOUT_MS); else done(false); }
      function done(found) { clearTimeout(timer); waiters.delete(waiter); resolve(found); }
      function waiter(found, stamp) { if (!found) done(false); else if (stamp >= since) done(true); }
      waiters.add(waiter);
    });
  }
  const unseen = () => hidden ? PRIVATE : 'No picture. The screen may be protected, such as a password or permission screen. Do not guess. Tell the user.';
  // A picture sent before the last answer, or long enough ago, may have been seen.
  const known = () => frames.findLast(f => f.seen || now() - f.at >= SEEN_MS);

  // Steps that find their target by its words. Android looks for it again at every step.
  async function runSteps(call, plan, moved) {
    const pressed = [];
    let at = 0, code = 'ok', why, places;
    stepping = {heard:''};
    try {
      for (; at < plan.steps.length; at++) {
        const step = plan.steps[at];
        if (held) await rest();
        if (call.stopped || ended) { ({code, why} = stepProblem('stopped')); break; }
        if (plan.batch && !limits.allows(step.log)) { code = 'limit'; why = LIMIT_ANSWER[limits.kind]; break; }
        const began = now();
        // `after` makes Android wait for the page that the step before it opens.
        const reply = await direct(step.run, {...step.params, after:moved || at > 0});
        if (reply.code !== 'ok') ({code, why} = hidden ? {code:'private', why:PRIVATE} : stepProblem(reply.code));
        if (plan.batch) {
          log(step.log, code, now() - began);
          limits.result(step.log, code);
        }
        if (code !== 'ok') { places = reply.places; break; }
        if (reply.pressed) pressed.push(reply.pressed);
      }
    } finally { stepping = undefined; }
    // Pictures from before the steps show something else.
    forget();
    frames.length = 0;
    const outcome = code === 'ok' ? {result:'ok', ...(pressed.length && {pressed:plan.batch ? pressed : pressed[0]})}
      : {error:stepsAnswer(plan, at, why), code, ...(places && {places})};
    if (code === 'stopped') requestFrame(SETTLE_MS);
    if (ended || code === 'stopped') return {...outcome, moved:true};
    const shown = await look(SETTLE_MS);
    return {...outcome, moved:true, screen:shown ? 'A new picture of the screen was just sent.'
      : unseen()};
  }

  /** Marks a place for the user's own finger. */
  async function show(call) {
    const plan = pointPlan(call.args);
    forgetLesson();
    const {code, places, careful, words} = await direct('teach_point', plan);
    if (code !== 'ok') {
      const {code:kind, why} = hidden ? {code:'private', why:PRIVATE} : stepProblem(code);
      owed = kind !== 'private' && kind !== 'stopped' && teach;
      return {error:'Nothing is marked. ' + why.replace('use click', 'give x and y instead of text') + (kind === 'not_found' ? unmarked(words) : ''), code:kind,
        ...(places && {places}), ...(words?.length && {words})};
    }
    if (call.stopped || ended) return {error:'Stopped by the user.', code:'stopped'};
    lesson = {talk:now()};
    watch();
    chased = false;
    return pointed({careful, words}, plan.say);
  }

  async function run(call, moved) {
    if (call.name === 'task_done') {
      // It decided that nothing is missing now.
      owed = false;
      chased = true;
      return {result:'ok', scheduling:'SILENT', finished:true};
    }
    if (hidden && call.name !== 'end_session') return {error:PRIVATE, code:'private'};
    if (call.name === 'start_learning') {
      asked = true;
      const {code} = await direct('start_learning', {});
      asked = false;
      return code === 'ok' ? {result:'ok', note:'배우기 모드를 켰습니다. 지금부터 아래를 따릅니다.\n' + teachRules} : {error:'The phone could not do it.', code};
    }
    if (teach && !LEARNING.has(call.name)) return {error:TEACHING, code:'teaching'};
    if (call.name === 'point_to') return show(call);
    if (call.name === 'change_ways') {
      const plan = wayPlan(call.args, ways);
      const {code, ways:next} = await direct('ways_change', plan);
      if (code === 'ok') ways = waysOf(next);
      return wayAnswer(code, ways);
    }
    const command = directCommand(call.name);
    if (command) {
      const answer = directAnswer(command, await direct(call.name, directArguments(call.name, call.args)));
      if (answer.error) return answer;
      if (call.stopped) return {error:'Stopped by the user.', code:'stopped'};
      if (!command.opens && !command.tell) return {...answer, worked:true};
      const shown = await look(command.opens ? LAUNCH_SETTLE_MS : SETTLE_MS);
      return {...answer, moved:true, tell:command.tell, screen:shown ? 'A new picture of the screen was just sent.' : unseen()};
    }
    const steps = stepPlan(call.name, call.args);
    if (steps) return runSteps(call, steps, moved);
    const picture = moved ? frames.at(-1) : known() ?? frames.at(-1);
    if (!picture) return {code:'protected', error:'The current screen cannot be shared, for example a password or permission screen. Ask the user to handle it.'};
    const plan = planCall(call.name, call.args, picture);
    if (plan.end) return {end:true, result:'ok'};
    if (moved && plan.aimed) return {code:'order', error:'Not executed. The previous action may have changed the screen. Look at the new picture first.'};
    let outcome = {result:'ok'};
    if (plan.commands) {
      declined = secretive = false;
      const updates = plan.commands.map(command => ({op:'ready', command_id:'g' + ++serial, command,
        input_video_capture_ntp_ms:picture.stamp}));
      const {results} = await commands({type:'computer.commands', batch_seq:batch++, updates});
      if (results.some(r => r.status === 'failed')) outcome = {code:'invalid', error:'Not executed. The action is not valid here.'};
      else if (results.some(r => r.status !== 'succeeded')) outcome = {code:secretive ? 'private' : declined ? 'declined' : call.stopped ? 'stopped'
        : plan.skipped ? 'not_found' : 'changed', error:
        secretive ? SECRET
          : declined ? 'The user declined this action on the phone. Do not try it again. Ask what they want instead.'
          : call.stopped ? 'Stopped by the user.'
          : plan.skipped ?? 'Not completed. The screen changed, or the target does not accept this input. Check the new picture.'};
      if (plan.passive) return outcome;
    }
    if (call.stopped) return {error:'Stopped by the user.', code:'stopped'};
    const shown = await look(plan.settle ?? SETTLE_MS);
    return {...outcome, moved:true, screen:shown ? 'A new picture of the screen was just sent.'
      : unseen()};
  }

  async function drain() {
    if (running) return;
    while (queue.length && !ended) {
      const group = queue.shift();
      running = group;
      const functionResponses = [];
      let moved = false, end = false, worked = 0, errors = 0, finished = false, spoken = false;
      // Several calls in one message were all sent before the model could hear that it has to stop.
      if (limits.kind && group.calls.some(c => !['end_session','task_done'].includes(c.name)) && limits.deaf())
        { running = undefined; return finish(failure('loop')); }
      for (const call of group.calls) {
        if (held) await rest();
        if (ended || group.link !== link) break;
        if (call.cancelled) continue;
        let answer;
        const began = now(), known = functionDeclarations.some(f => f.name === call.name) || call.name === 'task_done';
        try {
          answer = end ? {error:'Session is ending.', code:'stopped'}
            : call.quit ? {error:QUIT, code:'stopped'}
            : call.learning ? {error:TEACHING, code:'teaching'}
            : call.rewritten ? {error:REWRITTEN, code:'stopped'}
            : call.paused ? {code:'paused'}
            : limits.allows(call.name) ? await run(call, moved) : {error:LIMIT_ANSWER[limits.kind], code:'limit'};
        }
        catch (error) {
          if (!(error instanceof BadCall)) { running = undefined; return finish(error); }
          answer = {error:error.message, code:'invalid'};
        }
        const took = now() - began;
        if (held) await rest();
        if (call.learning && answer.error) answer = {...answer, error:TEACHING, code:'teaching'};
        if (call.quit) answer = {...answer, ...(answer.error ? {error:QUIT, code:'stopped'} : {note:QUIT})};
        else if (call.rewritten) answer = answer.error ? {...answer, error:REWRITTEN, code:'stopped'} : answer;
        else if (call.paused && !answer.end && !ended && group.link === link) {
          // The user may have done something by hand meanwhile, so the model gets a new picture first.
          frames.length = 0;
          const shown = await look(SETTLE_MS);
          answer = {...answer, ...(answer.result ? {note:PAUSED} : {error:PAUSED, code:'paused'}), moved:true,
            screen:shown ? 'A new picture of the screen was just sent.' : unseen()};
        }
        const {end:ending, moved:changed, finished:quiet, worked:did, tell:say, code = answer.error ? 'failed' : 'ok', ...response} = answer;
        // Only the name of the function and a fixed word for the result. Never an argument or a text.
        log(known ? call.name : 'unknown', code, took);
        if (code !== 'limit' && !group.dropped) {
          limits.result(call.name, code);
          if (response.error && limits.kind) response.error += ' ' + LIMIT_ANSWER[limits.kind];
        }
        spoken ||= Boolean(say);
        if (response.error) errors++;
        else if (quiet) finished = true;
        else if ((changed || did) && call.name !== 'look' && call.name !== 'wait') worked++;
        end ||= Boolean(ending);
        moved ||= Boolean(changed);
        if (!call.cancelled) functionResponses.push({id:call.id, name:call.name, response});
      }
      running = undefined;
      if (ended) return;
      if (group.dropped) continue;
      if (end) { setTimeout(() => finish(), 1500); return; }
      if (group.link !== link || !connected) { dropped = true; mend(); continue; }
      for (const f of frames) f.seen = true;
      if (functionResponses.length) {
        unsaved = true;
        policy.answered({worked, errors, finished, tell:spoken, silent:teach});
        send({toolResponse:{functionResponses}});
        // Something was done for the user. Silence alone, which is also the answer to other people's talk, does not count.
        if (!finished) stir();
        // What was done is on the screen. Now the model thinks about the next step.
        if (finished) busy(false); else expect();
      }
    }
    tell();
  }

  function cancel(ids) {
    let current = false;
    early = early.filter(call => !ids.includes(call.id));
    for (const group of [running, ...queue]) for (const call of group?.calls ?? []) {
      if (!ids.includes(call.id)) continue;
      call.cancelled = call.stopped = true;
      current ||= group === running;
    }
    if (current) {
      redirect();
      if (stepping) void direct('stop_steps', {});
    }
  }

  function showCaption(complete) {
    if (policy.holding || !caption.trim()) return;
    if (!complete && now() - captionAt < 400) return;
    captionAt = now();
    if (writing) return answer(caption.replace(/\s+/g, ' ').trim().slice(0, ANSWER_MAX), Boolean(complete) && asks(caption));
    return announce(captionTail(caption));
  }
  /** Everything that is said passes here first. */
  function hear(content) {
    const words = content.inputTranscription?.text;
    const called = byName && typeof words === 'string' && name.add(words);
    if (called) {
      // While it speaks itself, its own voice could have come back, and an answer needs no other sign.
      if (!speaking()) chirp();
      if (asleep) return wake('name', content);
      stir();
      log('called', 'name', 0);
    }
    return asleep ? overhear(content) : speech(content);
  }
  function speech({interrupted, outputTranscription, inputTranscription, generationComplete, turnComplete, sound}) {
    // What the model still says after a pause is not played, so it is not shown either.
    if (paused) sound = outputTranscription = undefined;
    if (interrupted) {
      caption = '';
      talked = false;
      policy.reset();
      if (running) halt();
    }
    if (typeof inputTranscription?.text === 'string' && inputTranscription.text.trim()) {
      policy.heard();
      prodded = asking = false;
      unanswered = true;
      clearTimeout(mute);
      busy(true);
      if (lesson) lesson.talk = now();
      quitting = owed = chased = false;
      // The words can arrive in pieces.
      if (stepping && haltWords.test(stepping.heard += inputTranscription.text)) halt();
      if (/[\p{L}\p{N}]/u.test(inputTranscription.text.replace(/<[^>]*>/g, ''))) limits.words();
    }
    if (sound || outputTranscription?.text) {
      stir();
      clearTimeout(mute);
      unanswered = false;
      // The first word is a sign of life. More may come before the turn is over.
      if (!talked) expect();
      talked = true;
    }
    if (sound) policy.sound();
    if (typeof outputTranscription?.text === 'string') {
      if (outputTranscription.text) policy.sound();
      if (lesson && outputTranscription.text) lesson.talk = now();
      caption = (caption + outputTranscription.text).slice(-2000);
    }
    const complete = Boolean(generationComplete || turnComplete);
    if (complete && !unanswered && !running && !queue.length) busy(false);
    if (policy.judge(caption, complete) === 'dropped') caption = '';
    const said = caption;
    const shown = sound && !outputTranscription && !complete ? undefined : showCaption(turnComplete);
    if (turnComplete) {
      const halted = quitting;
      quitting = false;
      caption = '';
      if (byName) name.end();
      if (!running && !queue.length) {
        const {mute:still, done} = policy;
        policy.settle(said);
        asking = !halted && asks(said);
        if (talked && !done && !teach && !halted) {
          clearTimeout(mute);
          log('waits_for_you', asks(said) ? 'asked' : 'told', 0);
        } else if (still && !halted) prod();
        follow(said);
        talked = false;
      }
    }
    return shown;
  }

  // `event` is one parsed server message. The host has already played its audio.
  async function receive(event) {
    if (ended || !event || typeof event !== 'object') return;
    const {sessionResumptionUpdate:resume, serverContent, toolCall, toolCallCancellation, goAway} = event;
    if (event.setupComplete) {
      clearTimeout(timeout);
      connected = connectedOnce = true;
      linkedAt = now();
      if (!started) {
        started = true;
        // Whoever pressed start wants to speak now, so it begins awake.
        stir();
        if (byName) { showAwake(true); drowse(); }
        ready();
        if (task) send({realtimeInput:{text:task}});
      } else if (fresh) {
        fresh = false;
        // This model has seen no picture yet.
        frames.length = 0;
        requestFrame(0);
        if (task) send({realtimeInput:{text:task}});
      } else mend();
      tell();
    }
    if (resume?.resumable && typeof resume.newHandle === 'string' && resume.newHandle) {
      handle = resume.newHandle;
      unsaved = false;
    }
    if (serverContent) await hear(serverContent);
    if (toolCallCancellation && Array.isArray(toolCallCancellation.ids)) cancel(toolCallCancellation.ids);
    if (toolCall && Array.isArray(toolCall.functionCalls) && started && asleep) {
      if (early.length + toolCall.functionCalls.length > 32) throw Error('Too many pending function calls');
      early.push(...toolCall.functionCalls.map(({id, name}) => ({link, id, name})));
      // Silence needs no waiting. The rest is told whether somebody called after all.
      if (early.every(call => call.name === 'task_done')) refuse(NOT_CALLED); else expire();
    } else if (toolCall && Array.isArray(toolCall.functionCalls) && started) {
      if (queue.length >= 16 || toolCall.functionCalls.length > 16) throw Error('Too many pending function calls');
      clearTimeout(mute);
      unanswered = false;
      if (toolCall.functionCalls.some(f => f?.name !== 'task_done')) expect(); else busy(false);
      // Asked for before the model could read what the user wrote. Without this one more press could follow a written 그만.
      const rewritten = letters.length > 0 || now() - lettered < CROSSED_MS;
      queue.push({link, calls:toolCall.functionCalls.map(({id, name, args}) => ({id, name, args, paused, quit:quitting, rewritten:rewritten && name !== 'task_done'}))});
      if (policy.acting(toolCall.functionCalls.every(f => f?.name === 'task_done')) === 'dropped') caption = '';
      void drain();
    }
    // Move to a new connection between actions, not in the middle of one. If
    // the server closes first, closed() takes the same path.
    if (goAway) leaving = true;
    if (leaving && connected && handle && !unsaved && !running && !queue.length && !early.length) restart();
  }
  // The user pressed No on the phone's own confirmation.
  function decline() { declined = true; }
  function secret() { secretive = true; }

  return {open, closed, receive, frame, decline, stop, hold, quit, shut, secret, learn, did, wake, write, read, get active() { return started && !ended; }};
}
