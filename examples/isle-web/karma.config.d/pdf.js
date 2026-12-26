// The PDF reader's part of the page (kpui-pdf.mjs and PDF.js in pdfjs/) and the documents of
// WebPdfTest, at /kpui-page/ as the page has them beside its script.
;(function (config) {
    config.files = (config.files || []).concat(['kotlin/kpui-pdf.mjs', 'kotlin/pdfjs/**', 'kotlin/pdfs/*'].map(pattern => ({ pattern, included: false, watched: false })));
    config.proxies = Object.assign(config.proxies || {}, { '/kpui-page/kpui-pdf.mjs': '/base/kotlin/kpui-pdf.mjs', '/kpui-page/pdfjs/': '/base/kotlin/pdfjs/', '/kpui-page/pdfs/': '/base/kotlin/pdfs/' });
})(config);
