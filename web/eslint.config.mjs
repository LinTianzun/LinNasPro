import js from '@eslint/js'
import vue from 'eslint-plugin-vue'
import tseslint from 'typescript-eslint'
import prettier from 'eslint-config-prettier'

export default [
  {
    ignores: ['dist/**', 'node_modules/**', 'coverage/**', 'e2e/**', 'playwright-report/**']
  },
  js.configs.recommended,
  ...tseslint.configs.recommended,
  ...vue.configs['flat/essential'],
  {
    files: ['**/*.vue'],
    languageOptions: {
      parserOptions: { parser: tseslint.parser }
    }
  },
  {
    rules: {
      // 项目约定：单文件组件用单单词名（OverviewView 等已有多单词，但 LnModal/LnCard 这类 ui 组件是单单词派生）
      'vue/multi-word-component-names': 'off',
      // 图表/趋势组件需要注入 svg 字符串
      'vue/no-v-html': 'off',
      // 不用 any 会引入大量噪音，先只告警
      '@typescript-eslint/no-explicit-any': 'warn',
      '@typescript-eslint/no-unused-vars': [
        'warn',
        { argsIgnorePattern: '^_', varsIgnorePattern: '^_', caughtErrors: 'none' }
      ],
      'no-console': ['warn', { allow: ['warn', 'error'] }],
      'no-empty': ['error', { allowEmptyCatch: true }],
      // TypeScript 自己负责未定义检查
      'no-undef': 'off'
    }
  },
  prettier
]
