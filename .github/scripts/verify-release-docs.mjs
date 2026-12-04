import { readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';

const repositoryRoot = new URL('../../', import.meta.url);
const releaseUrl = 'https://github.com/hoons1994/ShutterSoundZero/releases';
const latestUrl = `${releaseUrl}/latest`;
const gradlePath = 'app/build.gradle.kts';
const releaseTagPattern = /^v\d+\.\d+\.\d+$/;
const changesHeading = '## 주요 변경 사항';
const noteSections = ['## 설치 전 필독', changesHeading, '## 사용 안내', '## 업데이트 안내', '## 검증'];
const readmes = [
  {
    path: 'README.md',
    intro: /^\*\*([^*\r\n]+)\*\*에서는[^\r\n]*/m,
    download: /^- 최신 APK:[^\r\n]*/m,
  },
  {
    path: 'README.en.md',
    intro: /^This guide covers \*\*([^*\r\n]+)\*\*[^\r\n]*/m,
    download: /^- Download the official APK from[^\r\n]*/m,
  },
  {
    path: 'README.ja.md',
    intro: /^このガイドは\*\*([^*\r\n]+)\*\*[^\r\n]*/m,
    download: /^- 正式版のAPKは[^\r\n]*/m,
  },
];

function readRepositoryFile(path) {
  try {
    return readFileSync(new URL(path, repositoryRoot), 'utf8');
  } catch (error) {
    if (error.code === 'ENOENT') return undefined;
    throw error;
  }
}

function findNoteHeadings(lines) {
  const headings = [];
  let fence;
  for (const [index, text] of lines.entries()) {
    const delimiter = text.match(/^ {0,3}(`{3,}|~{3,})(.*)$/);
    if (fence) {
      if (delimiter && delimiter[1][0] === fence[0] && delimiter[1].length >= fence.length && !delimiter[2].trim()) {
        fence = undefined;
      }
    } else if (delimiter) {
      fence = delimiter[1];
    } else {
      const marker = text.match(/^#{1,6}(?=[ \t]|$)/)?.[0];
      if (marker) headings.push({ text, index, level: marker.length });
    }
  }
  return headings;
}

function checkReleaseNoteFormat(lines, report) {
  const headings = findNoteHeadings(lines);
  const summary = lines.slice(2, headings[1]?.index).join('\n').trimEnd();
  const summaryBlock = /^(?:[-+*](?:\s|$)|\d+[.)]\s|>|#{1,6}(?:\s|$)|`{3,}|~{3,}|(?:-+|=+|\*{3,}|_{3,})$)/;
  if (/\n[ \t]*\n/.test(summary) || /^(?: {4}|\t)/.test(summary) ||
      summary.split('\n').some(line => summaryBlock.test(line.trim()))) {
    report(3, 'summary', summary, 'one paragraph below the version heading');
  }
  if (!headings.some(({ text }) => text === changesHeading)) {
    report(1, 'required section', undefined, changesHeading);
  }

  let section;
  let lastSectionIndex = -1;
  for (const [position, { text, index, level }] of headings.entries()) {
    const lineNumber = index + 1;
    const blankLines = lines.slice(index + 1).findIndex(line => line.trim());
    if (blankLines !== 1) {
      report(lineNumber, 'blank lines after heading', blankLines < 0 ? undefined : blankLines, 1);
    }
    if (position === 0) continue;

    const previousContent = lines.slice(0, index).findLastIndex(line => line.trim());
    const blankLinesBefore = index - previousContent - 1;
    if (blankLinesBefore !== 1) {
      report(lineNumber, 'blank lines before heading', blankLinesBefore, 1);
    }

    if (level === 2) {
      section = text;
      const sectionIndex = noteSections.indexOf(text);
      if (sectionIndex === -1) {
        report(lineNumber, 'section heading', text, ...noteSections);
      } else if (sectionIndex <= lastSectionIndex) {
        report(lineNumber, 'section order', text, `unique sections in this order: ${noteSections.join(', ')}`);
      }
      lastSectionIndex = Math.max(lastSectionIndex, sectionIndex);
    } else if (level !== 3 || section !== changesHeading || !/^### \S/.test(text)) {
      report(lineNumber, 'heading level', text, `a ## section or a ### subsection under ${changesHeading}`);
    }

    const nextHeading = headings[position + 1];
    const content = lines.slice(index + 1, nextHeading?.index).filter(line => line.trim());
    const hasContent = content.join('\n').replace(/<!--[\s\S]*?-->/g, '').split('\n')
      .some(line => !/^(?:[-+*]|\d+[.)])?$/.test(line.trim()));
    if (!hasContent && !(text === changesHeading && nextHeading?.level === 3)) {
      report(lineNumber, 'section body', content.join('\n') || undefined, 'section content');
    }
    if (section === changesHeading) {
      const invalid = content.find((line, item) => !/^- \S/.test(line) && !(item > 0 && /^ {2,}\S/.test(line)));
      if (invalid) report(lineNumber, 'change list', invalid, 'a list item beginning with "- "');
    }
  }
}

export function verifyReleaseDocs(read = readRepositoryFile) {
  const errors = [];
  function addError(path, field, actual, ...expected) {
    const values = expected.map(value => JSON.stringify(value)).join(' or ');
    errors.push(`${path}: ${field}: expected ${values}, actual ${JSON.stringify(actual) ?? '(missing)'}`);
  }

  function expect(path, field, actual, ...expected) {
    if (!expected.includes(actual)) {
      addError(path, field, actual, ...expected);
    }
  }

  const guides = readmes.map(({ path, intro, download }) => {
    const markdown = read(path);
    return { path, markdown, intro: markdown?.match(intro), downloadLine: markdown?.match(download)?.[0] };
  });
  const guideVersions = guides.map(({ intro }) => intro?.[1]).filter(version => releaseTagPattern.test(version));
  // Prefer the version shared by two guides so the error identifies the outlier.
  const guideVersion = guideVersions.find((version, index) => guideVersions.includes(version, index + 1)) ?? guideVersions[0];

  for (const { path, intro, downloadLine } of guides) {
    expect(path, 'APK download URL', downloadLine?.match(/\[GitHub Releases\]\(([^)\r\n]*)\)/)?.[1], latestUrl);

    if (guideVersion) {
      expect(path, 'guide version', intro?.[1], guideVersion);
      const noteUrl = intro?.[0].match(/\[(?:[^\]\r\n]+ 릴리스 노트|Release notes|リリース情報)\]\(([^)\r\n]*)\)/)?.[1];
      expect(path, 'guide release notes URL', noteUrl,
        `.github/release-notes/${guideVersion}.md`, `${releaseUrl}/tag/${guideVersion}`);
    } else {
      addError(path, 'guide version', intro?.[1], 'a numeric version in vX.Y.Z format');
    }
  }

  const korean = guides[0];
  const badge = korean.markdown?.match(/^\[!\[Version\]\(https:\/\/img\.shields\.io\/badge\/Version-([^-\r\n]+)-[^)\r\n]*\)\]\(([^)\r\n]*)\)/m);
  if (guideVersion) {
    expect(korean.path, 'version badge', badge?.[1], guideVersion.slice(1));
    expect(korean.path, 'release notes link label', korean.intro?.[0].match(/\[([^\]\r\n]+) 릴리스 노트\]/)?.[1], guideVersion);
  }
  expect(korean.path, 'version badge URL', badge?.[2], latestUrl);

  const versionName = read(gradlePath)?.match(/^[ \t]*versionName[ \t]*=[ \t]*"([^"\r\n]*)"/m)?.[1];
  const releaseTag = `v${versionName}`;
  if (releaseTagPattern.test(releaseTag)) {
    const notesPath = `.github/release-notes/${releaseTag}.md`;
    const lines = read(notesPath)?.split(/\r?\n/);
    const expectedHeading = `# ${releaseTag}`;
    expect(notesPath, 'release heading', lines?.[0], expectedHeading);
    if (lines?.[0] === expectedHeading) {
      checkReleaseNoteFormat(lines, (line, field, actual, ...expected) =>
        addError(`${notesPath}:${line}`, field, actual, ...expected));
    }
  } else {
    addError(gradlePath, 'versionName', versionName, 'a numeric version in X.Y.Z format');
  }

  if (errors.length) throw new Error(errors.join('\n'));
  return { releaseTag, guideVersion };
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  try {
    const { releaseTag, guideVersion } = verifyReleaseDocs();
    console.log(`Release docs passed (app release: ${releaseTag}, README guides: ${guideVersion})`);
  } catch (error) {
    console.error(error.message);
    process.exitCode = 1;
  }
}
