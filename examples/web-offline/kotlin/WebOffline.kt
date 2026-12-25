package dev.kpui.examples.offline

/**
 * Has the page open without a network from now on: hands the files it was loaded from to its
 * service worker (`offline.js` in [base]), which keeps them, with the [others] there that an app
 * may ask for later. Call it once the page runs, so that only a version that starts is kept. A
 * browser without service workers, or that gives a private window none, needs the network as before.
 *
 * An installed page also asks the browser not to clear away what is written in it when the disk
 * fills up. A page in a tab does not, since Firefox puts that question to the user.
 */
internal fun keepForOffline(base: String, others: List<String> = emptyList()) = keepForOffline(base, others.joinToString(" "))

private fun keepForOffline(base: String, others: String) {
    js(
        """{
            // Once the first frames are through.
            setTimeout(async () => {
                try {
                    if (matchMedia('(display-mode: standalone)').matches && navigator.storage?.persist) navigator.storage.persist();
                    if (!navigator.serviceWorker) return;
                    await navigator.serviceWorker.register(base + 'offline.js');
                    const worker = (await navigator.serviceWorker.ready).active;
                    worker.postMessage({ keep: performance.getEntriesByType('resource').map(file => file.name).concat(others.split(' ').filter(path => path).map(path => base + path)) });
                } catch (e) {
                    console.info('The page needs the network: ' + e);
                }
            }, 2000);
        }""",
    )
}
