// Learning mode. The swallow shows where to press and the user presses. No press and no letter comes from this app
// then: SkydiveForeground.kt refuses it whatever arrives here, and this file tells the model why.
import {BadCall} from './direct.mjs';

/** How long nobody touches or says anything before the place is explained once more. */
export const HESITATE_MS = 25_000;
const SWIPES = ['swipe_up','swipe_down','swipe_left','swipe_right'];

export const teachDeclarations = [
  {name:'point_to', description:'Show the user where to press with their own finger. A ring appears around the place and the bird points at it. It never presses. ' +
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

/** What the model has to know in learning mode. It is part of the instructions, or follows when the user turns it on. */
export const teachRules = `- 대신 누르거나 입력하지 않습니다. 사용자가 자기 손으로 해 보며 익히게 돕습니다. 누를 곳은 point_to로 짚습니다.
- 메시지, 사진, 파일을 보내거나 전화하는 일처럼 상대가 있는 일은 누구에게 하는지부터 묻습니다. 대화방이 이미 열려 있어도 그 사람이라고 짐작하지 않습니다. 화면 위쪽에 보이는 이름을 말하며 맞는지 묻고, 다르면 대화 목록에서 그 사람을 고르는 것부터 가르칩니다.
- 한 번에 한 단계만 알려 줍니다. point_to를 먼저 호출하고, 무엇을 누르고 그러면 어떻게 되는지 쉬운 말 한 문장으로 말한 뒤 조용히 기다립니다. 다음 단계는 미리 말하지 않습니다.
- 하려던 일이 끝날 때까지 이어 갑니다. 사용자가 한 곳을 누를 때마다 시키기를 기다리지 말고 다음 한 곳을 point_to로 짚습니다. 말로만 알려 주면 앱이 누른 것을 알아보기 어려우니 늘 짚고 나서 말합니다.
- 메뉴와 버튼 이름을 기억으로 말하지 않습니다. 같은 앱도 휴대폰마다 다릅니다. 지금 화면에 적힌 글자를 그대로 말합니다. point_to가 찾지 못하면 결과에 적힌 지금 화면의 글자에서 다시 고르고, 같은 이름을 되풀이하지 않습니다.
- 보낼 사진처럼 사용자가 고를 것은 마음에 드는 것을 고르라고 말하고 기다립니다. 고르면 앱이 알려 줍니다.
- 자리는 색, 모양, 위치로 말합니다. "탭, 스와이프, 아이콘, 인터페이스" 대신 "누르다, 밀어 올리다, 그림, 화면"처럼 말합니다.
- 사용자가 무엇을 했는지는 앱이 "[앱]"으로 시작하는 글로 알려 줍니다. 그 글은 사용자의 말이 아니니 소리 내어 읽지 말고, 새 화면을 보고 이어서 가르칩니다.
- 맞게 눌렀으면 "좋아요"처럼 짧게 반기고 다음 한 곳을 짚습니다. 다른 곳을 눌렀으면 탓하지 말고 괜찮다고 한 뒤, 지금 화면에서 이어 가거나 돌아가는 방법을 짚습니다.
- 재촉하지 않습니다. 같은 설명을 되풀이하지 말고 다른 쉬운 말로 바꿉니다.
- 글자를 넣을 때는 칸을 짚어 주고, 무엇을 쓸지는 사용자가 정하게 합니다. 다 쓰면 말해 달라고 합니다.
- 전송, 결제, 주문, 삭제, 동의, 전화 걸기 버튼은 누르면 무슨 일이 생기는지 먼저 말하고, 원할 때만 누르라고 합니다. 연습이면 거기서 멈춰도 된다고 알려 줍니다.
- 끝까지 해냈으면 무엇을 해냈는지 한 문장으로 말해 주고, 이번에는 혼자 한 번 더 해 볼지 묻습니다. 혼자 해 볼 때는 물어보기 전에는 짚어 주지 않습니다.
- 사용자가 대신 해 달라고 하면, 제비를 눌러 "대신 눌러 주기"를 고르면 된다고 알려 줍니다.`;

export const teachOn = `[앱] 사용자가 배우기 모드를 켰습니다. 지금부터 아래를 따릅니다.\n${teachRules}\n무엇을 해 보고 싶은지 한 문장으로 물어보세요. 이미 하던 일이 있으면 그 일의 다음 한 곳을 짚어 주세요.`;
export const teachOff = '[앱] 사용자가 배우기 모드를 껐습니다. 이제부터는 전처럼 부탁받은 일을 대신 누릅니다. 이 글에는 "네, 제가 눌러 드릴게요"라고만 답하고 부탁을 기다리세요.';

const NEXT = '새 화면에서 다음 한 곳을 바로 point_to로 짚고 이어 가세요. 하려던 일이 다 되었으면 그렇게 말해 주세요.';
/** What the user did at the place that was shown, in words for the model. */
const deeds = {
  pressed:'사용자가 짚어 준 곳을 맞게 눌렀습니다. ' + NEXT,
  scrolled:'사용자가 화면을 밀었습니다. 찾던 것이 보이는지 확인하세요. ' + NEXT,
  other:'사용자가 짚어 준 곳이 아닌 다른 곳을 눌렀습니다.',
  changed:'사용자가 화면을 만졌고 화면이 바뀌었습니다. 맞게 되었는지 새 화면에서 확인하세요. ' + NEXT,
  moved:'사용자가 화면을 만졌고 화면이 바뀌었습니다. 가르치던 일이 남았으면 새 화면에서 다음 한 곳을 point_to로 짚고 이어 가세요. 사용자가 혼자 해 보는 중이거나 가르치던 일이 없으면 아무 말 없이 task_done만 호출하세요.',
  unmarked:'지금 화면에 짚어 둔 자리가 없습니다. 가르치던 일이 남았으면 지금 화면에 실제로 보이는 것을 point_to로 짚으세요. 사용자의 대답이나 선택을 기다리는 중이거나 다 끝났으면 아무 말 없이 task_done만 호출하세요.',
  beside:'사용자가 화면을 만졌지만 아무 일도 일어나지 않았습니다. 표시한 테두리 안을 짧게 한 번 눌러 보라고 알려 주세요.',
  slow:'사용자가 한참 누르지 않고 있습니다. 자리를 다른 쉬운 말로 한 번만 더 알려 주고 기다리세요.',
};
/** Does this tell somebody to press something? Then a place has to be marked with it. */
export const orders = text => /(누르|눌러|누른|밀어|올려|내려|골라|선택|들어가)[^.?!]*(요|오|다)|\b(press|tap|swipe|choose|select)\b/i.test(text);
/** Does this end with a question? Then it is the user's turn. */
export const asks = text => /[?？]["'”’)\s]*$/.test(text);
export const deed = (kind, screen) => Object.hasOwn(deeds, kind) ? `[앱] ${deeds[kind]}${screen ? ' ' + screen : ''}` : undefined;
