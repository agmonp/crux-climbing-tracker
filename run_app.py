"""Launch the local application at http://127.0.0.1:8765."""
import uvicorn

from climb_app.server import app

if __name__ == '__main__':
    server = uvicorn.Server(uvicorn.Config(app, host='127.0.0.1', port=8765,
                                           timeout_graceful_shutdown=3))
    app.state.server = server  # Lets the page's "close CRUX" button stop the process.
    server.run()
