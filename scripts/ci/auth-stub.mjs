// SOMENTE CI/local: substitui o login do Mekano-Serverless nos testes do Newman.
// Gera um par EdDSA efemero, grava a chave publica no diretorio informado e emite tokens em
// POST /auth/token/equipe. Nao confere senha: escuta apenas em 127.0.0.1.
//
// Uso: node scripts/ci/auth-stub.mjs <diretorio-da-chave-publica> [porta]
import { generateKeyPairSync, sign } from 'node:crypto';
import { chmodSync, mkdirSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { join } from 'node:path';

const [certsDir, porta = '9000'] = process.argv.slice(2);
if (!certsDir) {
  console.error('uso: node auth-stub.mjs <diretorio-da-chave-publica> [porta]');
  process.exit(1);
}

const PERFIS = new Map([
  ['almoxarife', { sub: '00000000-0000-0000-0000-000000000001', groups: ['almoxarife'] }],
  ['administrador', { sub: '00000000-0000-0000-0000-000000000002', groups: ['administrador'] }],
]);

const { publicKey, privateKey } = generateKeyPairSync('ed25519');

const b64 = (objeto) => Buffer.from(JSON.stringify(objeto)).toString('base64url');

function emitirToken({ sub, groups }) {
  const agora = Math.floor(Date.now() / 1000);
  const corpo = `${b64({ alg: 'EdDSA', typ: 'JWT' })}.${b64({
    iss: 'mekano-api', aud: 'mekano-api', sub, groups, iat: agora, exp: agora + 3600,
  })}`;
  return `${corpo}.${sign(null, Buffer.from(corpo), privateKey).toString('base64url')}`;
}

function responder(res, status, corpo) {
  res.writeHead(status, { 'Content-Type': 'application/json' });
  res.end(JSON.stringify(corpo));
}

const servidor = createServer((req, res) => {
  if (req.method !== 'POST' || req.url !== '/auth/token/equipe') {
    responder(res, 404, { erro: 'rota inexistente' });
    return;
  }
  let dados = '';
  req.on('data', (parte) => { dados += parte; });
  req.on('end', () => {
    let perfil;
    try {
      perfil = PERFIS.get(JSON.parse(dados).usuario);
    } catch {
      perfil = undefined;
    }
    if (!perfil) {
      responder(res, 401, { erro: 'usuario desconhecido' });
      return;
    }
    responder(res, 200, { access_token: emitirToken(perfil), token_type: 'Bearer', expires_in: 3600 });
  });
});

// O container roda com outro UID: a chave publica precisa ser legivel por todos.
mkdirSync(certsDir, { recursive: true });
chmodSync(certsDir, 0o755);
const arquivo = join(certsDir, 'publicKey.pem');
servidor.listen(Number(porta), '127.0.0.1', () => {
  writeFileSync(arquivo, publicKey.export({ type: 'spki', format: 'pem' }));
  chmodSync(arquivo, 0o644);
  console.log(`auth-stub em http://127.0.0.1:${porta}; chave publica em ${arquivo}`);
});
