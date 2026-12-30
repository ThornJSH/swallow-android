// Decides whether a part of phone-check.sh passed, from what the pretend Gemini wrote down. Until 0.8.1 a part that
// did not finish was only printed, and the check called it a success all the same.
// Usage: node tests/phone-verdict.mjs <part> <folder>. Prints a line for everything that is wrong and then exits with 1.
import {readFileSync} from 'node:fs';
import {join} from 'node:path';
import {pathToFileURL} from 'node:url';

/** Every line of a log: when, what, and the rest of the line. Marks of phone-check.sh carry the counts so far. */
export function lines(text) {
  const all = [];
  for (const line of text.split('\n')) {
    let m = /^(\d+\.\d) mark (\S+) pictures=(\d+) sound=(\d+)/.exec(line);
    if (m) { all.push({at:+m[1], kind:'mark', more:m[2], pictures:+m[3], sound:+m[4]}); continue; }
    m = /^(\d+\.\d) (\d+) (\S+) (\S+) ?(.*)$/.exec(line);
    if (!m) continue;
    const one = {at:+m[1], link:+m[2], model:m[3], kind:m[4], more:m[5].trim()};
    if (one.kind === 'answer') {
      try { [, one.name, one.result, one.extra] = JSON.parse(one.more)[0]; } catch { one.result = 'unreadable'; }
    }
    all.push(one);
  }
  return all;
}

const declined = /declined this action/, missing = /not on the screen now/, stayed = /This app stays away from that/;
const unsettled = /still loading or changing/, stopped = /Stopped by the user/;
// What has to come back for each scene of steps() in fake-gemini.mjs, in this order.
export const steps = [['search','ok'], ['search-again',/already has text/], ['search-replaced','ok'], ['hide-keyboard','ok'],
  ['same-words',/More than one place/], ['second-one','ok'], ['offscreen',/outside the visible part/], ['disabled',/greyed out/],
  ['covered',/lies over it/], ['missing',missing], ['hold-no',declined], ['three-pages','ok'], ['wait-for','ok'],
  ['send-no',declined], ['send-yes','ok'], ['enter-no',declined], ['hide-keyboard','ok'], ['delete-no',declined],
  ['delete-closed','ok'], ['cancel-no',declined], ['settings','ok'], ['settings-back','ok'], ['settings-search','ok'],
  ['late-turning','ok'], ['late-growing','ok'], ['never-still',unsettled], ['beside-moving','ok'], ['stop-late',stopped],
  ['page-again','ok'], ['stop',stopped], ['password',stayed]];

const pressed = /사용자가 짚어 준 곳을 눌렀습니다/, other = /짚어 준 곳이 아닌 다른 곳을 눌렀습니다/, turned = /화면을 만졌고 화면이 바뀌었습니다/;
// What learning mode answers to each lesson, and what it has to tell the model afterwards, in this order.
const lessons = {spoken:[undefined, [/짚어 둔 자리가 없습니다/, turned]], waits:['ok', [turned]], wrong:['ok', [pressed]], add:['ok', [pressed]],
  next:['ok', [other, pressed]], send:['ok', [/아무 일도 일어나지 않았습니다/, /한참 화면을 만지지 않았습니다/, pressed]], field:['ok', [pressed]],
  'send-typed':['ok', [pressed]], mute:['ok', [turned]], swipe:['ok', [/화면을 밀었습니다/]], spot:['ok', []], two:[/More than one place/, []],
  gone:[missing, []], away:['ok', [turned]], icon:['ok', [pressed]]};

const fits = (want, got) => want instanceof RegExp ? want.test(got ?? '') : want === got;
const short = got => got === undefined ? 'nothing' : `"${String(got).slice(0, 160)}"`;

const parts = {
  steps(read, wrong) {
    const log = lines(read('fake-new-steps.txt'));
    const begun = log.flatMap((l, i) => l.kind === 'begin' ? [i] : []);
    let next = 0;
    for (const [name, want] of steps) {
      const at = begun.findIndex((from, i) => i >= next && log[from].more === name);
      if (at < 0) { wrong(`steps: ${name} never began`); continue; }
      next = at + 1;
      const from = begun[at], first = log[from];
      const answer = log.slice(from, begun[next]).find(l => l.kind === 'answer');
      if (!fits(want, answer?.result)) wrong(`steps: ${name} answered ${short(answer?.result)} instead of ${want}`);
      // Nothing may keep the user waiting without an end, and a stop counts at once.
      if (name === 'never-still' && answer && answer.at - first.at > 30) wrong(`steps: ${name} took ${(answer.at - first.at).toFixed(1)} s`);
      const halt = want === stopped && log.slice(from).find(l => l.kind === 'mark' && l.more === 'stop');
      if (want === stopped && (!halt || answer && answer.at - halt.at > 4)) wrong(`steps: ${name} did not stop at once`);
    }
    const odd = begun.map(i => log[i].more).find(name => !steps.some(s => s[0] === name));
    if (odd) wrong(`steps: phone-verdict.mjs does not know what ${odd} should answer`);
    if (!log.some(l => l.kind === 'scene-over')) wrong('steps: the scenes did not come to their end');
  },
  direct(read, wrong) {
    const log = lines(read('fake-new-direct.txt')), answers = log.filter(l => l.kind === 'answer');
    const want = [['set_flashlight','ok'], ['change_volume','ok'], ['change_volume','ok'], ['set_alarm','ok'], ['set_timer','ok'],
      // Nothing was playing before, so there is nothing to go on with.
      ['control_media',/^ok$|Nothing started playing/], ['open_connection_settings','ok'], ['open_connection_settings','ok'],
      ['open_dialer','ok'], ['open_dialer',/may hold only digits/], ['open_directions','ok'], ['open_camera','ok'], ['set_flashlight','ok'],
      ['control_media',/must be one of/], ['control_media',/must be one of/], ['control_media',/Stopped after 3 failures/], ['control_media',/Stopped after 3 failures/],
      ...Array(30).fill(['set_flashlight','ok']), ['set_flashlight',/limit of 30 actions/]];
    want.forEach(([name, result], i) => {
      const got = answers[i];
      if (got?.name !== name || !fits(result, got.result)) wrong(`direct: call ${i + 1}, ${name}, answered ${short(got?.result)} instead of ${result}`);
    });
    if (!log.some(l => l.kind === 'client-close')) wrong('direct: the app did not end the session of a model that goes on and on');
  },
  menu(read, wrong) {
    const log = lines(read('fake-new-menu.txt')), answers = log.filter(l => l.kind === 'answer');
    const halted = /Stopped by the user with a button/;
    const want = [...Array(23).fill('ok'), halted, halted, 'ok', 'ok', 'ok', 'ok'];
    want.forEach((result, i) => { if (!fits(result, answers[i]?.result)) wrong(`menu: call ${i + 1} answered ${short(answers[i]?.result)} instead of ${result}`); });
    const mark = name => log.find(l => l.kind === 'mark' && l.more === name) ?? {pictures:NaN, sound:NaN, at:NaN};
    const [a, b, c] = ['paused','still-paused','resumed-for-4-s'].map(mark);
    if (a.pictures !== b.pictures || a.sound !== b.sound) wrong('menu: pictures or sound left the phone during the pause');
    if (!(c.pictures > b.pictures && c.sound > b.sound)) wrong('menu: pictures and sound did not go on after the pause');
    if (!(log.find(l => l.kind === 'resumed')?.at > b.at)) wrong('menu: a call did not wait for the end of the pause');
    const [d, e, f] = ['muted','still-muted','unmuted'].map(mark);
    if (d.sound !== e.sound) wrong('menu: sound left the phone while the microphone was off');
    if (!(f.sound > e.sound)) wrong('menu: the microphone did not come back');
    const [g, h, i, j] = ['speaking','writing','still-writing','talks-again'].map(mark);
    if (h.sound !== i.sound) wrong('menu: sound left the phone while the user wrote');
    if (!(h.pictures > g.pictures)) wrong('menu: no picture came with what the user wrote');
    if (!(j.sound > i.sound)) wrong('menu: the microphone did not come back after writing');
    for (const kind of ['drew','client-close']) if (!log.some(l => l.kind === kind)) wrong(`menu: never saw ${kind}`);
  },
  call(read, wrong) {
    const log = lines(read('fake-new-call.txt')), answers = log.filter(l => l.kind === 'answer' && l.name !== 'task_done');
    const want = [['go_home','ok'], ['go_home',/Nobody called you by name/], ['go_home','ok'], ['go_home','ok'], ['do_steps',/Stopped by the user with a button/]];
    want.forEach(([name, result], i) => {
      const got = answers[i];
      if (got?.name !== name || !fits(result, got.result)) wrong(`call: call ${i + 1}, ${name}, answered ${short(got?.result)} instead of ${result}`);
    });
    if (answers.length > want.length) wrong('call: more was answered than asked');
    // Sound goes on while it rests, or nobody could call.
    const marks = log.filter(l => l.kind === 'mark');
    if (!(marks[1]?.sound > marks[0]?.sound)) wrong('call: no sound left the phone while it waited for its name');
    if (!log.some(l => l.kind === 'scene-over')) wrong('call: the scenes did not come to their end');
  },
  write(read, wrong) {
    const log = lines(read('fake-new-write.txt')), answers = log.filter(l => l.kind === 'answer' && l.name !== 'task_done');
    const newer = /just written something new/;
    const want = [['do_steps',declined], ['do_steps',newer], ['go_home',newer], ['change_ways','ok']];
    want.forEach(([name, result], i) => {
      const got = answers[i];
      if (got?.name !== name || !fits(result, got.result)) wrong(`write: call ${i + 1}, ${name}, answered ${short(got?.result)} instead of ${result}`);
    });
    if (log.find(l => l.kind === 'ways')?.more !== 'told') wrong('write: the ways of the user were not in the instructions');
    const marks = log.filter(l => l.kind === 'mark'), mark = name => marks.find(l => l.more === name) ?? {pictures:NaN};
    if (mark('open').pictures !== mark('still-open').pictures) wrong('write: pictures left the phone while the box was open');
    if (!(mark('pictures-again').pictures > mark('still-open').pictures)) wrong('write: no pictures after the box had closed');
    if (marks.some(l => l.sound)) wrong('write: sound left the phone');
    // The model has to see the page that the words are about.
    const letters = log.flatMap((l, i) => l.kind === 'text' && !l.more.startsWith('[앱]') ? [i] : []);
    if (letters.length !== 4) wrong(`write: ${letters.length} of 4 letters arrived`);
    for (const i of letters) if (log.slice(0, i).findLast(l => ['picture','text','answer'].includes(l.kind))?.kind !== 'picture') wrong(`write: no picture came right before "${log[i].more}"`);
    if (!log.some(l => l.kind === 'scene-over')) wrong('write: the scenes did not come to their end');
  },
  teach(read, wrong) {
    const log = lines(read('fake-new-teach.txt')), teaching = /Learning mode is on/;
    const until = kind => log.slice(0, log.findIndex(l => l.kind === kind) + 1);
    const refused = until('refused-all').filter(l => l.kind === 'answer');
    if (refused.length !== 10 || !refused.every(l => teaching.test(l.result))) wrong(`teach: ${refused.filter(l => teaching.test(l.result)).length} of 10 calls were refused`);
    const shown = log.flatMap((l, i) => l.kind === 'shown' ? [i] : []);
    Object.entries(lessons).forEach(([name, [want, told]], i) => {
      const at = shown[i];
      if (log[at]?.more !== name) return wrong(`teach: the lesson ${name} never came`);
      const answer = log.slice(shown[i - 1] ?? 0, at).findLast(l => l.kind === 'answer');
      if (want && !fits(want, answer?.result)) wrong(`teach: ${name} answered ${short(answer?.result)} instead of ${want}`);
      const next = log.findIndex((l, j) => j > at && l.kind === 'mark' && l.more === 'go');
      const texts = log.slice(at, next < 0 ? undefined : next).filter(l => l.kind === 'text').map(l => l.more);
      let from = 0;
      for (const words of told) {
        const found = texts.findIndex((text, j) => j >= from && words.test(text));
        if (found < 0) { wrong(`teach: after ${name} the app did not say ${words}`); break; }
        from = found + 1;
      }
    });
    const end = log.slice(log.findIndex(l => l.kind === 'helped') - 1);
    if (end[0]?.result !== 'ok') wrong('teach: the app did not help again after the user chose that');
    if (!teaching.test(end.filter(l => l.kind === 'answer')[1]?.result)) wrong('teach: learning mode did not come back');
    if (!log.some(l => l.kind === 'client-close')) wrong('teach: the session did not end');
  },
  private(read, wrong) {
    const log = lines(read('private-log-never.txt')), app = lines(read('private-log-app.txt'));
    const same = (log, from, to, what) => {
      const [a, b] = [from, to].map(name => log.find(l => l.kind === 'mark' && l.more === name));
      if (!a || !b) wrong(`private: ${what} was never checked`);
      else if (a.pictures !== b.pictures) wrong(`private: ${b.pictures - a.pictures} pictures left the phone on ${what}`);
    };
    const answers = log.filter(l => l.kind === 'answer');
    for (let i = 1; i <= 5; i++) {
      same(log, 'shown-' + i, 'still-' + i, 'private page ' + i);
      if (!stayed.test(answers[i - 1]?.result)) wrong(`private: the touch on page ${i} answered ${short(answers[i - 1]?.result)}`);
    }
    same(app, 'in-app', 'still-in-app', 'the app that the user added');
    if (!lines(read('private-log-ask.txt')).some(l => l.kind === 'ready')) wrong('private: asking each time was never checked');
    const typed = lines(read('fake-new-typing.txt')).filter(l => l.kind === 'answer').map(l => l.result);
    const no = /number of an account, a card or a person/;
    [no, no, no, no, no, no, 'ok', 'ok', 'ok', no].forEach((want, i) => { if (!fits(want, typed[i])) wrong(`private: typing ${i + 1} answered ${short(typed[i])} instead of ${want}`); });
  },
  live(read, wrong) {
    const caret = lines(read('fake-new-caret.txt')), limits = lines(read('fake-new-limits.txt'));
    const [a, b] = ['say-cursor','cursor-over'].map(name => caret.find(l => l.kind === 'mark' && l.more === name)?.pictures);
    if (!(b - a <= 12)) wrong(`live: ${b - a} pictures in 60 s of a blinking cursor`);
    const letter = caret.findIndex(l => l.kind === 'mark' && l.more === 'letter');
    if (letter < 0 || !(caret.slice(letter).find(l => l.kind === 'picture')?.at - caret[letter].at < 10)) wrong('live: a new letter was not shown to the model');
    if (!caret.some(l => l.kind === 'client-close')) wrong('live: the total time did not end the session');
    const models = limits.filter(l => l.kind === 'setup').map(l => l.model).join(' ');
    if (models !== 'gemini-3.8-live gemini-4-live gemini-live-1') wrong(`live: the models in turn were ${models || 'none'}`);
    if (!limits.some(l => l.kind === 'client-close' && l.link === 3)) wrong('live: silence did not end the session');
  },
  // These two look at their own results in phone-check.sh.
  all() {},
  sound() {},
};

/** What is wrong with a part, one line each. `read` gives the text of a file in the folder of the results. */
export function verdict(part, read) {
  const found = [];
  if (!Object.hasOwn(parts, part ?? '')) return [`There is no part called ${part}, so nothing was checked`];
  parts[part](name => { try { return read(name); } catch { found.push(`${part}: ${name} is missing`); return ''; } }, line => found.push(line));
  return found;
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const found = verdict(process.argv[2], name => readFileSync(join(process.argv[3], name), 'utf8'));
  for (const line of found) console.log(line);
  process.exitCode = found.length ? 1 : 0;
}
