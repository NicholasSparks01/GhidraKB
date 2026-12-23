// Passes requests on to the server with the token added: MCP's conformance tests
// can't send one, and the server doesn't do without.
//   node with-token.mjs <listen on> <server's port> <token>
import http from "node:http";

const [listen, server, token] = process.argv.slice(2);

http.createServer((request, response) => {
  // Everything else as it came, Host and Origin included: those are tested.
  const headers = { ...request.headers, authorization: `Bearer ${token}` };
  const onward = http.request(
    { host: "127.0.0.1", port: server, method: request.method, path: request.url, headers },
    (answer) => {
      response.writeHead(answer.statusCode, answer.headers);
      answer.pipe(response);
    });
  onward.on("error", () => response.writeHead(502).end());
  request.pipe(onward);
}).listen(Number(listen), "127.0.0.1", () => console.log(`READY ${listen}`));
