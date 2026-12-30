// js/home.js - Home page year and version
(function() {
    function initHome() {
        Coderive.updateYear('.currentYear');
        Coderive.fetchVersion();
    }

    Coderive.on('partialsLoaded', initHome);
    Coderive.whenReady(initHome);
})();
