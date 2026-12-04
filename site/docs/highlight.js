// Colours the Kotlin and shell samples of the guides with the classes of the landing page's
// code card (.k keyword, .t type, .f function, .s string, .n number, .c comment). A few rules
// are enough for the samples here, and the site stays without dependencies or a build step.
(function () {
  var KEYWORDS = /^(class|object|interface|fun|val|var|private|override|open|abstract|data|init|return|if|else|for|while|in|is|when|true|false|null|import|package|by|this|super)$/;
  var TOKEN = /(\/\/[^\n]*|#[^\n]*)|("(?:[^"\\\n]|\\.)*")|(\b\d+(?:\.\d+)?f?\b)|(\b[A-Za-z_][A-Za-z0-9_]*\b)/g;

  function escape(text) {
    return text.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
  }

  function span(cls, text) {
    return '<span class="' + cls + '">' + escape(text) + '</span>';
  }

  function highlight(code, shell) {
    var out = '';
    var last = 0;
    TOKEN.lastIndex = 0;
    var match;
    while ((match = TOKEN.exec(code)) !== null) {
      out += escape(code.slice(last, match.index));
      last = TOKEN.lastIndex;
      var text = match[0];
      if (match[1]) {
        // `#` starts a comment in shell samples only; in Kotlin it does not occur.
        out += (match[1][0] === '#' && !shell) ? escape(text) : span('c', text);
      } else if (match[2]) {
        out += span('s', text);
      } else if (match[3]) {
        out += shell ? escape(text) : span('n', text);
      } else if (shell) {
        out += escape(text);
      } else if (KEYWORDS.test(text)) {
        out += span('k', text);
      } else if (/^[A-Z]/.test(text)) {
        out += span('t', text);
      } else if (code[last] === '(' && /^(fun )$/.test(code.slice(match.index - 4, match.index))) {
        out += span('f', text);
      } else {
        out += escape(text);
      }
    }
    return out + escape(code.slice(last));
  }

  var blocks = document.querySelectorAll('pre code.language-kotlin, pre code.language-shell');
  Array.prototype.forEach.call(blocks, function (block) {
    block.innerHTML = highlight(block.textContent, block.classList.contains('language-shell'));
  });
})();
