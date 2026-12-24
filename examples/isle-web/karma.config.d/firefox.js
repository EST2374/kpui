// -Pkpui.webBrowser=firefox (KPUI_WEB_BROWSER) runs the tests in the Firefox that FIREFOX_BIN
// names instead of a headless Chrome, as in kpui-web.
if (process.env.KPUI_WEB_BROWSER === 'firefox') config.browsers = ['FirefoxHeadless'];
