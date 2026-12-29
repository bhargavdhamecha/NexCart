const fs = require('fs');
const path = require('path');

const dir = path.join(__dirname, 'src/environments');
if (!fs.existsSync(dir)) {
  fs.mkdirSync(dir, { recursive: true });
}

const envContent = `export const environment = {
  production: true,
  apiUrl: '${process.env.API_URL || ''}'
};
`;

fs.writeFileSync(path.join(dir, 'environment.ts'), envContent);
