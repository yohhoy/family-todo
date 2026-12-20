// ESLint の設定。型情報を使うルール（recommendedTypeChecked）で src/ と test/ を検査する
import js from "@eslint/js";
import tseslint from "typescript-eslint";

export default tseslint.config(
  { ignores: ["node_modules/", ".wrangler/", "eslint.config.js", "tools/", ".backup-build/"] },
  js.configs.recommended,
  ...tseslint.configs.recommendedTypeChecked,
  {
    languageOptions: {
      parserOptions: { projectService: true, tsconfigRootDir: import.meta.dirname },
    },
    rules: {
      // Promise を返す決まりの関数（Deps の実装やテストの偽物）は、await が無くても async で書く
      "@typescript-eslint/require-await": "off",
      // 引数を使わないことを _ で示す
      "@typescript-eslint/no-unused-vars": ["error", { argsIgnorePattern: "^_", varsIgnorePattern: "^_" }],
    },
  },
);
