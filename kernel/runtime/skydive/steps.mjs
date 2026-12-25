// Pressing something by the words on it, and several such steps in one call. No positions here: Android looks for
// the words on the screen at the moment of each step, so a step can't hit what has moved. SkydiveSteps.kt runs them.
import {BadCall} from './direct.mjs';

export const MAX_STEPS = 6;
const TAP_TEXT = 80;

const wordsOn = 'The words on it, exactly as they are on the screen, for example 검색. One short label, not a sentence.';
const whichOne = {type:'INTEGER', description:'Only when several places have the same words: 1 is the topmost. A failed call lists them.'};
const stepActions = {
  open_app:{log:'open_app', run:'step_open', longest:80},
  tap:{log:'tap_text', run:'step_tap', longest:TAP_TEXT},
  type:{log:'type', run:'step_type', longest:2000},
  enter:{log:'press_key', run:'step_enter'},
  back:{log:'go_back', run:'step_back'},
  wait_for:{log:'wait_for', run:'step_wait', longest:TAP_TEXT},
};

export const stepDeclarations = [
  {name:'tap_text', description:'Tap the button, menu item, tab, list row or text field that has these words. Safer than click, because the phone finds the place itself. Use click only for a picture without words or when this fails.',
    parameters:{text:{type:'STRING', description:wordsOn}, which:whichOne}, required:['text']},
  {name:'do_steps', description:`Do 2 to ${MAX_STEPS} simple steps in a row without waiting for a new picture, for example tap a search field, type, enter. ` +
      'Use it only when you already know the words of every step. It stops at the first step that fails. ' +
      'Never put sending, paying, ordering, deleting, agreeing or allowing in it: do that alone, after the user said yes.',
    parameters:{steps:{type:'ARRAY', description:'In this order.', items:{type:'OBJECT', properties:{
      action:{type:'STRING', enum:Object.keys(stepActions),
        description:'tap needs the words on the target. type writes into the field that has the cursor. enter submits a search. wait_for waits until these words are on the screen.'},
      text:{type:'STRING', description:'For open_app the name of the app, for tap and wait_for the words on the screen, for type what to write. Not for enter and back.'},
      which:whichOne,
      replace_all:{type:'BOOLEAN', description:'Only for type: true when the field has text that must be replaced.'}}, required:['action']}}}, required:['steps']},
];

function oneStep({action, text:words, which, replace_all:replace} = {}, place) {
  const kind = Object.hasOwn(stepActions, action ?? '') ? stepActions[action] : undefined;
  if (!kind) throw new BadCall(`${place}action must be one of: ${Object.keys(stepActions).join(', ')}.`);
  const params = {};
  if (kind.longest) {
    if (typeof words !== 'string' || !words.trim() || words.length > kind.longest)
      throw new BadCall(`${place}text must have 1 to ${kind.longest} characters.`);
    // Spaces matter only in what is typed.
    params.text = action === 'type' ? words : words.trim();
  }
  if (action === 'tap' && which !== undefined && which !== null) {
    const number = Number(which);
    if (!Number.isInteger(number) || number < 1 || number > 50) throw new BadCall(place + 'which must be a whole number from 1.');
    params.which = number;
  }
  if (action === 'type') params.replace = replace === true || replace === 'true';
  return {action, log:kind.log, run:kind.run, params};
}

/** Checks the whole call before anything moves. Undefined for every other function. */
export function stepPlan(name, args) {
  if (name === 'tap_text') return {steps:[oneStep({action:'tap', text:args?.text, which:args?.which}, '')]};
  if (name !== 'do_steps') return;
  const list = args?.steps;
  if (!Array.isArray(list) || !list.length || list.length > MAX_STEPS) throw new BadCall(`steps must hold 2 to ${MAX_STEPS} steps.`);
  return {batch:true, steps:list.map((step, i) => oneStep(step ?? {}, `Nothing was done. Step ${i + 1}: `))};
}

const stepProblems = {
  not_found:'These words are not on the screen now. Look at the new picture. Use the exact words, scroll, or use click.',
  unsettled:'The page was still loading or changing when the phone stopped looking, and these words had not come yet. Look at the new picture. If it still loads, use wait. If it is ready, use the exact words, scroll, or use click.',
  several:'More than one place has these words. Call it again with "which", or use click.',
  offscreen:'It is on this page but outside the visible part. Scroll to it first.',
  covered:'Something lies over it, for example the keyboard or a dialog. Close that first.',
  disabled:'It is greyed out and cannot be pressed now.',
  no_field:'No text field has the cursor. Tap the field first.',
  has_text:'The field already has text. Set replace_all to true to replace it, or leave it.',
  changed:'The screen changed, or the target does not accept this input. Check the new picture.',
  declined:'The user declined this action on the phone. Do not try it again. Ask what they want instead.',
  stopped:'Stopped by the user.',
  private:'It looks like the number of an account, a card or a person. This app never types those. Ask the user to type it.',
  protected:'The screen is protected right now, such as a password or permission screen. Ask the user to handle it.',
  no_app:'No single installed app matches that name. Use show_all_apps to look for it.',
};
/** Why a step was not done, in words for the model, and the one word for the log. */
export function stepProblem(code) {
  return Object.hasOwn(stepProblems, code ?? '') ? {code:code === 'no_app' || code === 'unsettled' ? 'not_found' : code, why:stepProblems[code]}
    : {code:'failed', why:'The phone could not do it.'};
}
/** What a failed step says about the ones before it. */
export function stepsAnswer({batch, steps}, at, why) {
  if (!batch) return 'Not executed. ' + why;
  const before = at === 0 ? 'Nothing was done.' : `Steps 1 to ${at} were done. Do not repeat them.`;
  return `${before} Step ${at + 1} of ${steps.length} (${steps[at].action}) was not done, and none after it. ${why}`;
}

/** Said while several steps run, these words end them. */
export const haltWords = /그만|멈춰|멈추|중지|스톱|스탑|잠깐|잠시만|취소|아니야|\b(stop|wait|cancel|halt)\b/i;
