// Commands that Android runs at once, without looking for a button on the screen. Each entry is a plain
// function schema: a name, a description, typed parameters and nothing about Gemini, so the same table can
// later describe the app to Android (AppFunctions) or to another assistant. SkydiveDirect.kt runs them.

/** Wrong arguments. The message goes back to the model and nothing reaches the phone. */
export class BadCall extends Error {}

const DAYS = ['mon','tue','wed','thu','fri','sat','sun'];
const str = (description, more) => ({type:'STRING', description, ...more});
const int = (description, minimum, maximum) => ({type:'INTEGER', description, minimum, maximum});

// `opens` marks a command that brings another app to the front, so the model gets a new picture.
// `tell` marks a result the user cannot see on the screen, so it has to be said.
export const directCommands = [
  {name:'set_flashlight', description:'Turn the phone\'s flashlight (손전등) on or off at once.',
    parameters:{on:{type:'BOOLEAN', description:'true for on, false for off.'}}, required:['on']},
  {name:'change_volume', description:'Change a volume at once. Use "voice" when the user cannot hear you, the assistant.',
    parameters:{
      action:str('"set" needs percent.', {enum:['up','down','set','mute','unmute']}),
      percent:int('Only for "set".', 0, 100),
      target:str('Default media.', {enum:['media','ring','alarm','voice']})}, required:['action']},
  {name:'set_alarm', tell:true, description:'Set an alarm in the clock app. If morning or evening is unclear, ask first.',
    parameters:{
      hour:int('24-hour clock. 7 is 7 in the morning, 19 is 7 in the evening.', 0, 23),
      minute:int('0 if not said.', 0, 59),
      days:{type:'ARRAY', description:'Only for an alarm that repeats every week.', items:{type:'STRING', enum:DAYS}},
      label:str('A short name for the alarm, only if the user gave one.')}, required:['hour','minute']},
  {name:'set_timer', tell:true, description:'Start a countdown timer in the clock app.',
    parameters:{seconds:int('Length in seconds. 3 minutes is 180.', 1, 86400),
      label:str('A short name, only if the user gave one.')}, required:['seconds']},
  {name:'open_camera', opens:true, description:'Open the camera ready to take a photo or a video. It does not press the shutter.',
    parameters:{mode:str('Default photo.', {enum:['photo','video']})}, required:[]},
  {name:'open_connection_settings', opens:true,
    description:'Open the Wi-Fi or Bluetooth settings page. Android lets no app switch them directly, so tap the switch on that page if the user asked to turn it on or off.',
    parameters:{page:str('Which page.', {enum:['wifi','bluetooth']})}, required:['page']},
  {name:'open_dialer', opens:true, description:'Open the phone app with a number filled in. It never places the call. The user presses the call button.',
    parameters:{number:str('A phone number the user said or that is on the screen. Digits, spaces, hyphens and a leading + only.')}, required:['number']},
  {name:'open_directions', opens:true, description:'Look up a destination in a map app (길 찾기).',
    parameters:{destination:str('Name or address of the place, as the user said it.'),
      travel:str('Only if the user said how.', {enum:['transit','walk','car']}),
      app:str('Only if the user named one, now or in the ways they wrote down (사용자의 방식).', {enum:['naver','kakao','google']})}, required:['destination']},
  {name:'control_media', description:'Play or pause the music, video or radio that is already open in some app.',
    parameters:{action:str('What to do.', {enum:['play','pause']})}, required:['action']},
];
const table = new Map(directCommands.map(command => [command.name, command]));
export const directCommand = name => table.get(name);

function value(name, spec, raw) {
  switch (spec.type) {
    case 'BOOLEAN': {
      const flag = raw === 'true' ? true : raw === 'false' ? false : raw;
      if (typeof flag !== 'boolean') throw new BadCall(name + ' must be true or false.');
      return flag;
    }
    case 'INTEGER': {
      const number = typeof raw === 'string' && raw.trim() ? Number(raw) : raw;
      if (!Number.isInteger(number) || number < spec.minimum || number > spec.maximum)
        throw new BadCall(`${name} must be a whole number from ${spec.minimum} to ${spec.maximum}.`);
      return number;
    }
    case 'ARRAY':
      if (!Array.isArray(raw) || raw.length > spec.items.enum.length || raw.some(item => !spec.items.enum.includes(item)))
        throw new BadCall(name + ' must list values from: ' + spec.items.enum.join(', ') + '.');
      return [...new Set(raw)];
  }
  if (typeof raw !== 'string' || !raw.trim() || raw.length > 200) throw new BadCall(name + ' must be a short text.');
  if (spec.enum && !spec.enum.includes(raw)) throw new BadCall(name + ' must be one of: ' + spec.enum.join(', ') + '.');
  return raw.trim();
}

/** Only declared and checked arguments cross to Android. */
export function directArguments(name, args) {
  const {parameters, required} = table.get(name);
  const clean = {};
  for (const [key, spec] of Object.entries(parameters)) {
    if (args?.[key] === undefined || args[key] === null || args[key] === '') {
      if (required.includes(key)) throw new BadCall(key + ' is missing.');
    } else clean[key] = value(key, spec, args[key]);
  }
  if (name === 'change_volume' && clean.action === 'set' && clean.percent === undefined) throw new BadCall('percent is missing.');
  // Codes such as *#06# run by themselves on some phones as soon as they are filled in.
  if (name === 'open_dialer' && !/^\+?[\d\s().-]{3,24}$/.test(clean.number))
    throw new BadCall('number may hold only digits, spaces, hyphens and a leading +.');
  return clean;
}

// What the phone answered, in words for the model.
const answers = {
  busy:'Not done. Another app is using the camera and its light.',
  unsupported:'Not done. No app or part of this phone can do this. Tell the user.',
  refused:'Not done. Android refused it, for example because Do Not Disturb is on. Tell the user.',
  nothing:'Not done. Nothing started playing. No app had anything to continue. Offer to open a music or video app.',
  protected:'Not done. The screen is protected right now, such as a password or permission screen. Ask the user to handle it.',
};
export function directAnswer({name, tell}, {code, confirmed, percent, shows} = {}) {
  if (code !== 'ok') return {error:answers[code] ?? 'Not done. The phone could not do it.', code:code in answers ? code : 'failed'};
  return {result:'ok',
    ...(percent !== undefined && {percent}),
    ...(tell && {note:confirmed ? 'The clock app has it. Tell the user in one short sentence what was set.'
      : 'It was sent to the clock app, but the phone cannot confirm it. Check the new picture if it shows. Tell the user in one short sentence what was set, and ask them to have a look at the clock app.'}),
    ...(shows === 'place' && {note:'The map app shows the place, not yet the route. Press its directions button if the user wants the way there.'}),
    ...(name === 'open_dialer' && {note:'The number is filled in. Do not press the call button unless the user clearly says so.'}),
  };
}
