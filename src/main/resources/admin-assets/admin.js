// Sends the CSRF token with every htmx request. The page carries it in meta tags; no inline script is
// allowed by the Content-Security-Policy.
document.addEventListener("htmx:config:request", (event) => {
    const token = document.querySelector('meta[name="_csrf"]');
    const header = document.querySelector('meta[name="_csrf_header"]');
    if (token && header) {
        event.detail.ctx.request.headers[header.content] = token.content;
    }
});
