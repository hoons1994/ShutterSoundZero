import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { verifyReleaseDocs } from './verify-release-docs.mjs';

const releases = 'https://github.com/hoons1994/ShutterSoundZero/releases';
const latest = `${releases}/latest`;
const targetNote = '.github/release-notes/v1.6.5.md';
const targetHeading = '# v1.6.5';
const changes = '## 주요 변경 사항\n\n- 변경 사항을 기록했습니다.';

function releaseDocs(guide = 'v1.6.4', release = guide) {
  return {
    'app/build.gradle.kts': `    versionName = "${release.slice(1)}"\n    versionNameSuffix = "-debug"`,
    [`.github/release-notes/${release}.md`]: `# ${release}\n\n${changes}\n`,
    'README.md': [
      `[![Version](https://img.shields.io/badge/Version-${guide.slice(1)}-orange.svg)](${latest})`,
      `**${guide}**에서는 기능을 개선했습니다. [${guide} 릴리스 노트](.github/release-notes/${guide}.md)`,
      `- 최신 APK: [GitHub Releases](${latest})`,
      '- v1.5.3 이하에서 전환: 이전 버전을 삭제하세요.',
    ].join('\r\n'),
    'README.en.md': [
      `This guide covers **${guide}**. [Release notes](${releases}/tag/${guide})`,
      `- Download the official APK from [GitHub Releases](${latest}). v1.5.5 was withdrawn.`,
      `Older releases include **v1.5.4**. [GitHub Releases](${releases}/tag/v1.5.4)`,
    ].join('\n'),
    'README.ja.md': [
      `このガイドは**${guide}**に対応しています。[リリース情報](${releases}/tag/${guide})`,
      `- 正式版のAPKは[GitHub Releases](${latest})からダウンロードできます。v1.5.5の配布は取り下げられています。`,
    ].join('\n'),
  };
}

const verify = files => verifyReleaseDocs(path => files[path]);

test('current guide fields and official download links agree while historical examples are ignored', () => {
  assert.deepEqual(verify(releaseDocs()), { releaseTag: 'v1.6.4', guideVersion: 'v1.6.4' });
});

test('reports the one stale README in any language with its expected and actual version', () => {
  for (const path of ['README.md', 'README.en.md', 'README.ja.md']) {
    const files = releaseDocs();
    files[path] = releaseDocs('v1.6.3')[path];
    assert.throws(() => verify(files), ({ message }) =>
      message.includes(`${path}: guide version: expected "v1.6.4", actual "v1.6.3"`) &&
      message.split('\n').every(line => line.startsWith(`${path}:`)));
  }
});

test('rejects a download link to the wrong repository or a fixed tag', () => {
  for (const url of ['https://github.com/other/ShutterSoundZero/releases/latest', `${releases}/tag/v1.6.4`]) {
    const files = releaseDocs();
    files['README.en.md'] = files['README.en.md'].replace(latest, url);
    assert.throws(() => verify(files), {
      message: `README.en.md: APK download URL: expected "${latest}", actual "${url}"`,
    });
  }
});

test('accepts release preparation before the new tag exists with latest download links intact', () => {
  // The checkout contents contain the new notes, with no Git refs or network available to the verifier.
  const files = releaseDocs('v1.6.4', 'v1.6.5');
  files['.github/release-notes/v1.6.4.md'] = '## v1.6.4\n\n- Historical notes';
  const checkedNotes = [];
  const result = verifyReleaseDocs(path => {
    if (path.startsWith('.github/release-notes/')) checkedNotes.push(path);
    return files[path];
  });
  assert.deepEqual(result, { releaseTag: 'v1.6.5', guideVersion: 'v1.6.4' });
  assert.deepEqual(checkedNotes, [targetNote]);
});

test('rejects a stale badge and a stale link to guide release notes', () => {
  const files = releaseDocs();
  files['README.md'] = files['README.md'].replace('Version-1.6.4', 'Version-1.6.3');
  files['README.ja.md'] = files['README.ja.md'].replace('/tag/v1.6.4', '/tag/v1.6.3');
  assert.throws(() => verify(files), ({ message }) =>
    message.includes('README.md: version badge: expected "1.6.4", actual "1.6.3"') &&
    message.includes('README.ja.md: guide release notes URL:') && message.includes(`actual "${releases}/tag/v1.6.3"`));
});

test('rejects version placeholders even when all guides use the same placeholder', () => {
  assert.throws(() => verify(releaseDocs('vX.Y.Z')), ({ message }) =>
    message.includes('README.md: guide version: expected "a numeric version in vX.Y.Z format", actual "vX.Y.Z"') &&
    message.includes('app/build.gradle.kts: versionName: expected "a numeric version in X.Y.Z format", actual "X.Y.Z"'));
});

test('requires notes at the release target path and rejects a heading copied from an earlier version', () => {
  const files = releaseDocs('v1.6.4', 'v1.6.5');
  delete files[targetNote];
  assert.throws(() => verify(files), {
    message: `${targetNote}: release heading: expected "${targetHeading}", actual (missing)`,
  });

  for (const heading of ['# v1.6.4', '## v1.6.5', '']) {
    files[targetNote] = `${heading}\n\n${changes}\n`;
    assert.throws(() => verify(files), {
      message: `${targetNote}: release heading: expected "${targetHeading}", actual "${heading}"`,
    });
  }
});

test('accepts a summary, grouped changes and optional sections in order with CRLF line endings', () => {
  const files = releaseDocs('v1.6.4', 'v1.6.5');
  files[targetNote] = [
    targetHeading,
    '이번 릴리스의 요약입니다.\r\n같은 문단에서 설명을 이어갑니다.',
    '## 설치 전 필독',
    '- 설치 전 확인 사항을 읽습니다.',
    '## 주요 변경 사항',
    '### 설정',
    '- 설정을 개선했습니다.\r\n  자세한 설명을 다음 줄에 적습니다.',
    '### 안정성',
    '- 안정성을 개선했습니다.',
    '## 사용 안내',
    '- 설정 화면에서 확인합니다.',
    '## 업데이트 안내',
    '- 기존 앱 위에 설치합니다.',
    '## 검증',
    '- 테스트 기기에서 설정 적용을 확인했습니다.',
  ].join('\r\n\r\n');
  assert.doesNotThrow(() => verify(files));
});

test('treats headings inside fenced usage examples as example text', () => {
  const files = releaseDocs('v1.6.4', 'v1.6.5');
  files[targetNote] = [
    targetHeading, '', changes, '', '## 사용 안내', '',
    '````markdown', '```', '## 주요 변경 사항', '```', '````', '',
    '~~~ini', '## 설정 파일 예시', '~~~', '', '## 검증', '', '- 형식을 확인했습니다.',
  ].join('\n');
  assert.doesNotThrow(() => verify(files));
});

test('accepts the copyable example in the release procedure with and without optional content', () => {
  const procedure = readFileSync(new URL('../../docs/RELEASE_AUTOMATION.md', import.meta.url), 'utf8');
  const exampleSection = procedure.replaceAll('\r\n', '\n').split('#### 릴리스 노트 복사용 예시\n')[1];
  const example = exampleSection?.match(/^```markdown\n([\s\S]+?)^```$/m)?.[1];
  assert.ok(example?.startsWith('# vX.Y.Z\n\n'));

  const fullNote = example.replace('# vX.Y.Z', targetHeading);
  const requiredSection = fullNote.match(/^## 주요 변경 사항\n\n(?:- [^\n]+\n)+/m)?.[0];
  assert.ok(requiredSection);

  const files = releaseDocs('v1.6.4', 'v1.6.5');
  files[targetNote] = fullNote;
  assert.doesNotThrow(() => verify(files));
  files[targetNote] = `${targetHeading}\n\n${requiredSection}`;
  assert.doesNotThrow(() => verify(files));
});

for (const [name, body, line, field, actual] of [
  ['missing changes section', '## 사용 안내\n\n- 안내', 1, 'required section', undefined],
  ['extra summary paragraph', `요약입니다.\n\n두 번째 문단입니다.\n\n${changes}`, 3, 'summary', '요약입니다.\n\n두 번째 문단입니다.'],
  ['summary rendered as a quote', `> 요약입니다.\n\n${changes}`, 3, 'summary', '> 요약입니다.'],
  ['summary rendered as a heading', `요약입니다.\n---\n\n${changes}`, 3, 'summary', '요약입니다.\n---'],
  ['missing blank line before a section', `${changes}\n## 검증\n\n- 결과`, 6, 'blank lines before heading', 0],
  ['missing blank line after heading', '## 주요 변경 사항\n- 변경', 3, 'blank lines after heading', 0],
  ['extra blank line after heading', '## 주요 변경 사항\n\n\n- 변경', 3, 'blank lines after heading', 2],
  ['plain text in changes', '## 주요 변경 사항\n\n변경 문장', 3, 'change list', '변경 문장'],
  ['wrong change list marker', '## 주요 변경 사항\n\n* 변경', 3, 'change list', '* 변경'],
  ['unknown section', `${changes}\n\n## 기타\n\n- 기타`, 7, 'section heading', '## 기타'],
  ['optional section out of order', `## 사용 안내\n\n- 안내\n\n${changes}`, 7, 'section order', '## 주요 변경 사항'],
  ['duplicate changes section', `${changes}\n\n${changes}`, 7, 'section order', '## 주요 변경 사항'],
  ['empty optional section', `${changes}\n\n## 사용 안내\n\n## 검증\n\n- 결과`, 7, 'section body', undefined],
  ['empty list item as the only section content', `${changes}\n\n## 검증\n\n-`, 7, 'section body', '-'],
  ['comment as the only section content', `${changes}\n\n## 검증\n\n<!-- 결과를 적습니다. -->`, 7, 'section body', '<!-- 결과를 적습니다. -->'],
  ['subsection outside changes', `${changes}\n\n## 사용 안내\n\n- 안내\n\n### 세부\n\n- 안내`, 11, 'heading level', '### 세부'],
]) {
  test(`rejects release note format with ${name}`, () => {
    const files = releaseDocs('v1.6.4', 'v1.6.5');
    files[targetNote] = `${targetHeading}\n\n${body}\n`;
    assert.throws(() => verify(files), ({ message }) => message.split('\n').some(error =>
      error.startsWith(`${targetNote}:${line}: ${field}: expected `) &&
      error.endsWith(`actual ${JSON.stringify(actual) ?? '(missing)'}`)));
  });
}
