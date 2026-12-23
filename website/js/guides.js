/* The links and instructions are already in the HTML. Keep searches on the device. */
(function () {
  const contents = document.querySelector('.on-page details');
  if (contents && matchMedia('(min-width: 901px)').matches) contents.open = true;

  const input = document.getElementById('find');
  if (input) {
    const entries = Array.from(document.querySelectorAll('.shelf li'));
    const shelves = document.querySelectorAll('.shelf');
    const count = document.getElementById('count');
    function filter() {
      const terms = input.value.toLowerCase().split(/[\s?-]+/).filter(word => word && !['a', 'the', 'on', 'to', 'how', 'do', 'i', 'my', 'in'].includes(word));
      let hits = 0;
      for (const item of entries) {
        const text = (item.dataset.topics + ' ' + item.textContent).toLowerCase();
        item.hidden = !terms.every(term => text.includes(term));
        if (!item.hidden) hits++;
      }
      for (const shelf of shelves) shelf.hidden = !shelf.querySelector('li:not([hidden])');
      count.textContent = !terms[0] ? '' : hits === 0 ? 'No matches. Try a shorter search or clear the field.' :
        hits === 1 ? '1 guide' : hits + ' guides';
    }
    input.addEventListener('input', filter);
    window.addEventListener('pageshow', filter);
  }

  document.querySelectorAll('pre').forEach(block => {
    const controls = document.createElement('div');
    const button = document.createElement('button');
    button.type = 'button';
    button.textContent = 'Copy code';
    button.setAttribute('aria-live', 'polite');
    controls.className = 'copy-block';
    controls.append(button);
    block.before(controls);
    let timer;
    button.addEventListener('click', async () => {
      clearTimeout(timer);
      try {
        await navigator.clipboard.writeText(block.textContent);
        button.textContent = 'Copied';
      } catch {
        const selection = window.getSelection();
        selection.selectAllChildren(block);
        button.textContent = 'Text selected. Use Copy';
      }
      timer = setTimeout(() => { button.textContent = 'Copy code'; }, 3000);
    });
  });
})();
