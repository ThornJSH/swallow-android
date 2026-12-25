// Made-up sounds with the rhythm of speech. The same numbers on every computer, because only whole numbers count.
function voice(pitch, formants, seconds) {
  let seed = 7;
  const noise = () => (seed = seed * 16807 % 2147483647) / 2147483647 - .5;
  return Int16Array.from({length:16000 * seconds}, (_, i) => {
    const t = i / 16000, f = pitch * (1 + .03 * Math.sin(9 * t));
    let sum = 0;
    for (let k = 1; k * f < 4000; k++) sum += Math.sin(2 * Math.PI * k * pitch * t + .3 * k * Math.sin(9 * t)) *
      formants.reduce((g, c, n) => g + Math.exp(-(((k * f - c * (1 + .2 * Math.sin((5 + n) * t))) / 160) ** 2)), .02);
    return Math.round(3000 * Math.max(0, Math.sin(7 * t)) * sum + 60 * noise());
  });
}
export const sounds = {low:voice(110, [500,1500,2500], 1.2), high:voice(215, [650,1900,2900], 1.8), brief:voice(160, [350,2200,3000], .5)};
