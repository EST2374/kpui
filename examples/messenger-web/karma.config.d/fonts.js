// The page's fonts (fonts/fonts.json and what it lists) at /kpui-page/fonts/, for the tests that draw.
;(function (config) {
    config.files = (config.files || []).concat([{ pattern: 'kotlin/fonts/*', included: false, watched: false }]);
    config.proxies = Object.assign(config.proxies || {}, { '/kpui-page/fonts/': '/base/kotlin/fonts/' });
})(config);
