// Being called by name. Several people may talk near the phone, and only the one who calls the swallow is meant.
// Whose voice it is doesn't matter here. The words come from the service, so they have left the phone already, and
// what this decides is only what the phone does with them. gemini.mjs asks it.

/** What people say to it. */
export const CALL = '제비야';
/** How long it goes on listening after it was called, did something or said something. Talk alone does not extend it. */
export const AWAKE_MS = 15_000;
/** The words of the user can arrive after the answer to them, because the service sends both without an order. */
export const LATE_MS = 1500;
/** How much longer it stays awake for an answer of the model. One that is still missing then will not come. */
export const OWED_MS = 20_000;
/** How much longer it listens to somebody who is still speaking when the time is over. */
export const TALK_MS = 10_000;
/** Shorter than this between two pieces of a transcript, they can be one word. The service itself ends a turn after 700 ms. */
const PIECE_MS = 1000;
const MARKS = /<[^>]*>/g;

// "제비야" as it sounds. ㅔ and ㅐ sound alike today and 젭이 is said like 제비, so a transcript can have any of them.
// Other words end the same way (수제비야, 언제 비야), so it has to begin a word.
const NAME = /(?<![가-힣])(?:[제재졔쟤]\s?비|[젭잽]\s?이)\s?(?:야|아(?![가-힣]))|\bj(?:e|ae)b(?:i|ee)[\s-]?ya\b/iu;
// Not the name, but near enough to be worth a line in the log on this phone, so that a missed call can be told from silence.
const NEAR = /[제재졔쟤젭잽채체째쩨세새]\s?[비피삐이]\s?[야아여]|(?<![가-힣])제비/u;

export const isCall = text => NAME.test(text);

/** Joins the pieces of a transcript and notices the name in them. */
export function nameListener(now) {
  let heard = '', at = 0;
  return {
    /** True when these words complete the name. Each call counts once. */
    add(text) {
      if (now() - at > PIECE_MS) heard += ' ';
      at = now();
      const piece = text.replace(MARKS, ' ');
      heard = (heard + piece).slice(-200);
      // A piece may follow the talk of somebody else without a space between them.
      if (!NAME.test(heard) && !NAME.test(piece)) return false;
      heard = '';
      return true;
    },
    /** What the turn that ends here was, for the log: 'near', 'other' or nothing at all. */
    end() {
      const kind = NEAR.test(heard) ? 'near' : /[\p{L}\p{N}]/u.test(heard) ? 'other' : '';
      heard = '';
      return kind;
    },
  };
}

/** Part of the instructions while it is called by name. The app decides when it listens, this only explains it. */
export const callRules = `- 마이크에는 옆 사람들의 말도 들어옵니다. 사용자가 "제비야"라고 부르고 하는 말과 그 뒤로 이어지는 대화가 당신에게 하는 말입니다. 시작한 직후이거나 사용자가 제비를 손으로 눌러 불렀으면 이름이 없을 수도 있습니다. 부르기 전의 말은 앱이 막으니, 당신에게 하는 부탁이나 대답으로 들리면 이름이 없어도 따릅니다.
- 사람들끼리 하는 말은 부탁이 아닙니다. 대답도 동작도 하지 말고 task_done만 호출하고, 나중에도 그 말을 부탁이나 대답으로 여기지 않습니다.
- 이름을 들으면 앱이 짹 소리로 대신 대답합니다. 이름만 불렀으면 아무 말 없이 task_done을 호출하고 이어질 말을 기다립니다.`;

/** Nobody had called when this was asked for. */
export const NOT_CALLED = 'Not done. Nobody called you by name, so people near the phone were talking to each other. It was not a request and never becomes one. Say nothing and call no function until you are called.';
/** The name came after this was asked for. What was meant before it can't be told from here, so nothing of it is done. */
export const CALLED_LATE = 'Not done, because the app heard your name only after this. The user has called you now. If it is what they asked you after calling, call it again. If it came from the talk before, forget it.';
