/* One name, one meaning and one way out for each recorder state (ui/RecorderWords.kt, core/RecorderState.kt). */
window.K = window.K || {};

K.SERVICE = 'Shizuku-Next';

K.words = function (state) {
  var rec = K.store.recorder;
  var name, meaning, action = null, run = null;
  switch (state) {
    case 'RECORDING': name = K.s('recording'); meaning = K.s('state_recording_body'); break;
    case 'PAUSED': name = K.s('paused'); meaning = K.s('state_paused_body'); action = K.s('resume'); run = function () { rec.pause(false); }; break;
    case 'CONNECTING': name = K.s('connecting'); meaning = K.s('checking_storage'); break;
    default: name = K.s('user_stopped_title'); meaning = K.s('user_stopped_body'); action = K.s('start_recorder'); run = rec.start;
  }
  return { name: name, meaning: meaning, action: action, run: run,
    working: state === 'RECORDING', needsPerson: state !== 'RECORDING' && state !== 'CONNECTING' };
};
