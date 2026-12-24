// Learning mode. The swallow shows where to press and the user presses. No press and no letter comes from this app
// then: SkydiveForeground.kt refuses it whatever arrives here, and this file tells the model why.
import {BadCall} from './direct.mjs';

/** How long nobody touches or says anything before the place is explained once more. */
export const HESITATE_MS = 25_000;
const SWIPES = ['swipe_up','swipe_down','swipe_left','swipe_right'];

export const teachDeclarations = [
  {name:'point_to', description:'Show the user where to press with their own finger, also when they only ask where something is. A ring appears around the place and the bird points at it. It never presses. ' +
      'It returns at once. Then say in one sentence what to press and what will happen, and wait. The app tells you what the user did.',
    parameters:{
      instruction:{type:'STRING', description:'One short, easy sentence that stays on the screen until the user pressed, for example 노란 말풍선을 눌러 보세요.'},
      text:{type:'STRING', description:'The words on the place, exactly as they are on the screen. Leave it out for a picture without words.'},
      which:{type:'INTEGER', description:'Only when several places have the same words: 1 is the topmost. A failed call lists them.'},
      x:{type:'INTEGER', description:'Only without text: the middle of the place, 0-999 from the left.'},
      y:{type:'INTEGER', description:'Only without text: the middle of the place, 0-999 from the top.'},
      gesture:{type:'STRING', enum:['tap','long_press',...SWIPES],
        description:'Default tap. The swipes show which way to move the finger to see more of a page, and need no place. swipe_up shows what is further down.'}},
    required:['instruction']},
  {name:'start_learning', description:'Turn on learning mode (배우기 모드), when the user says they want to learn it or press it themselves. Only the user can turn it off.',
    parameters:{}, required:[]},
];

const place = (raw, name) => {
  const number = typeof raw === 'string' && raw.trim() ? Number(raw) : raw;
  if (typeof number !== 'number' || !Number.isFinite(number) || number < 0 || number > 1000) throw new BadCall(name + ' must be an integer from 0 to 999.');
  return Math.min(999, Math.floor(number));
};
const given = value => value !== undefined && value !== null && value !== '';

/** Checked arguments for Android. */
export function pointPlan(args = {}) {
  const {instruction, text, which, x, y} = args ?? {};
  const gesture = args?.gesture || 'tap';
  if (typeof instruction !== 'string' || !instruction.trim()) throw new BadCall('instruction must be one short sentence.');
  const plan = {say:instruction.replace(/\s+/g, ' ').trim().slice(0, 120), gesture};
  if (SWIPES.includes(gesture)) return plan;
  if (gesture !== 'tap' && gesture !== 'long_press') throw new BadCall('Unknown gesture.');
  if (given(text)) {
    if (typeof text !== 'string' || !text.trim() || text.length > 80) throw new BadCall('text must have 1 to 80 characters.');
    plan.text = text.trim();
    if (given(which)) {
      const number = Number(which);
      if (!Number.isInteger(number) || number < 1 || number > 50) throw new BadCall('which must be a whole number from 1.');
      plan.which = number;
    }
  } else if (given(x) && given(y)) { plan.x = place(x, 'x'); plan.y = place(y, 'y'); }
  else throw new BadCall('Give the words on the place in text, or x and y.');
  return plan;
}

const CAREFUL = 'This button sends, pays, deletes, agrees or calls. Before anything else say what happens when it is pressed, and that they press it only if they want that. ' +
  'If it goes to somebody, say who: read the name at the top of the screen. If the user wanted somebody else, say so and do not let them press it. ';
const plain = text => text.toLowerCase().replace(/[^\p{L}\p{N}]/gu, '');
/** `words` is what really stands on the marked place. A name that the model only remembers may be another one. */
const named = (words, say) => words && !plain(say).includes(plain(words))
  ? `The words on this place are "${words}". Say exactly these words and no other name for it. ` : '';
export const pointed = ({careful, words}, say = '') => ({result:'ok', note:(careful ? CAREFUL : '') + named(words, say) +
  'The place is marked. Say one short, easy sentence now, then wait in silence. The app tells you when the user pressed. Do not explain the next step yet.'});

export const TEACHING = 'Not done. Learning mode is on, so this app presses and types nothing. Use point_to and let the user do it. ' +
  'If the user wants you to do it for them, ask them to press the bird and choose "대신 눌러 주기".';

/** Added to the answer when nothing could be marked. `words` is what can be pressed on the page now. */
export const unmarked = words => ' Do not tell the user to press it, because it may not be there.' + (words?.length
  ? ' The words list what can be pressed now. If one of them is the right one, call point_to with exactly these words. Otherwise mark a picture with x and y, or let the user swipe.' : '');

/** What the model has to know in learning mode. It is part of the instructions, or follows when the user turns it on.
 * These are principles. Before a line is added for one situation, look for the principle that would have covered it. */
export const teachRules = `- 누르고 쓰는 사람은 늘 사용자입니다. 당신은 사용자가 자기 손으로 해내도록 돕습니다. 무엇을 고르고, 쓰고, 보낼지도 사용자가 정합니다.
- 하려던 일이 끝날 때까지 이어 갑니다. 다음에 무엇이 필요한지는 시키기를 기다리지 말고 지금 화면을 보고 스스로 정합니다.
- 한 번에 한 곳만 가르칩니다. point_to로 먼저 짚고, 무엇을 누르면 어떻게 되는지 쉬운 말 한 문장으로 말한 뒤 조용히 기다립니다. 사용자는 짚은 자리를 보고 따라오므로, 말로만 알려 주지 않습니다.
- 스마트폰을 처음 쓰는 분도 알아들을 말로 합니다. 낯선 외래어 대신 보이는 글자, 색, 모양, 위치로 말합니다.
- 서두르게 하거나 탓하지 않습니다. 잘못 눌러도 괜찮다고 하고 지금 화면에서 길을 다시 찾습니다. 같은 설명이 통하지 않으면 다르게 설명합니다.
- 해내면 함께 기뻐하고, 혼자 다시 해 볼 기회를 줍니다. 혼자 해 볼 때는 물어보기 전에는 돕지 않습니다.
- "[앱]"으로 시작하는 글은 사용자가 화면에서 무엇을 했는지 앱이 알려 주는 것입니다.
- 사용자가 대신 해 달라고 하면, 제비를 눌러 "대신 눌러 주기"를 고르면 된다고 알려 줍니다.`;

export const teachOn = `[앱] 사용자가 배우기 모드를 켰습니다. 지금부터 아래를 따릅니다.\n${teachRules}\n하던 일이 있으면 배우면서 이어 가고, 없으면 무엇을 해 보고 싶은지 물어보세요.`;
export const teachOff = '[앱] 사용자가 배우기 모드를 껐습니다. 이제부터는 전처럼 부탁받은 일을 대신 누릅니다. 이 글에는 "네, 제가 눌러 드릴게요"라고만 답하고 부탁을 기다리세요.';

/** What happened on the screen. Only facts: what follows from them is for the model to decide, in every case the same way. */
const deeds = {
  pressed:'사용자가 짚어 준 곳을 눌렀습니다.',
  scrolled:'사용자가 화면을 밀었습니다.',
  other:'사용자가 짚어 준 곳이 아닌 다른 곳을 눌렀습니다. 짚은 자리는 그대로 있습니다.',
  changed:'사용자가 화면을 만졌고 화면이 바뀌었습니다.',
  moved:'사용자가 화면을 만졌고 화면이 바뀌었습니다.',
  beside:'사용자가 화면을 만졌지만 아무 일도 일어나지 않았습니다. 짚은 자리는 그대로 있습니다.',
  slow:'사용자가 한참 화면을 만지지 않았습니다. 짚은 자리는 그대로 있습니다.',
  unmarked:'지금 화면에 짚어 둔 자리가 없습니다.',
};
const DECIDE = '지금 화면과 사용자가 하려던 일을 보고 스스로 정하세요. 도울 것이 남았으면 이어 가고, 사용자의 차례이거나 다 끝났으면 task_done만 호출하세요.';
/** Does this end with a question? Then it is the user's turn. */
export const asks = text => /[?？]["'”’)\s]*$/.test(text);
export const deed = (kind, screen) => Object.hasOwn(deeds, kind) ? `[앱] ${deeds[kind]} ${DECIDE}${screen ? ' ' + screen : ''}` : undefined;
