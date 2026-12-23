const fieldLink = document.getElementById('field-preview');
const fieldImage = fieldLink.querySelector('img');
const motionButton = document.getElementById('field-motion');
const motionPreference = matchMedia('(prefers-reduced-motion: reduce)');
const fieldPoster = fieldImage.getAttribute('src');
let fieldPlaying = false;

function showFieldMotion(play) {
  fieldPlaying = play;
  const source = play ? 'assets/time-field.gif' : fieldPoster;
  fieldLink.href = fieldImage.src = source;
  motionButton.textContent = play ? 'Stop animation' : 'Play animation';
}

motionButton.addEventListener('click', () => showFieldMotion(!fieldPlaying));
motionPreference.addEventListener('change', () => showFieldMotion(!motionPreference.matches));
motionButton.hidden = false;
showFieldMotion(!motionPreference.matches);
