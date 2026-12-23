import 'dart:convert';
import 'dart:io';

/// Joins the coverage of all systems and fails when a line was never run:
///
///     dart tool/coverage.dart FOLDER [file of lib/ that is not in it ...]
///
/// In FOLDER, at any depth: `*.info` (Dart; a line counts when one system ran
/// it), `*.xml` (JaCoCo, Kotlin) and `*.json` (xccov, Swift). A Dart file that
/// no `.info` names must be listed, with the reason beside the call.
void main(List<String> args) {
  final Map<String, Map<int, int>> dart = <String, Map<int, int>>{};
  final List<String> missed = <String>[];
  int lines = 0;
  int reports = 0;
  void count(String file, int all, Iterable<Object> not) {
    lines += all;
    if (not.isNotEmpty) missed.add('$file: ${not.join(', ')}');
  }

  for (final File f in Directory(
    args.first,
  ).listSync(recursive: true).whereType<File>()) {
    final String path = f.path;
    if (path.endsWith('.info')) {
      reports++;
      _lcov(f.readAsLinesSync(), dart);
    } else if (path.endsWith('.xml')) {
      reports++;
      _jacoco(f.readAsStringSync(), count);
    } else if (path.endsWith('.json')) {
      reports++;
      _xccov(jsonDecode(f.readAsStringSync()), count);
    }
  }
  dart.forEach((String file, Map<int, int> hits) {
    count(file, hits.length, <int>[
      for (final MapEntry<int, int> e in hits.entries)
        if (e.value == 0) e.key,
    ]);
  });
  final Set<String> listed = args.skip(1).toSet();
  final Set<String> own = <String>{
    for (final FileSystemEntity f in Directory('lib').listSync(recursive: true))
      if (f.path.endsWith('.dart')) f.path.replaceAll(r'\', '/'),
  };
  for (final String f in own.difference(dart.keys.toSet())) {
    if (!listed.contains(f)) missed.add('$f: in no report');
  }
  for (final String f in listed) {
    if (!own.contains(f) || dart.containsKey(f)) {
      missed.add('$f: need not be listed');
    }
  }
  stdout.writeln('$lines lines in $reports reports');
  missed.forEach(stdout.writeln);
  if (missed.isNotEmpty || lines == 0) exitCode = 1;
}

void _lcov(List<String> report, Map<String, Map<int, int>> all) {
  Map<int, int> file = <int, int>{};
  for (final String l in report) {
    if (l.startsWith('SF:')) {
      final String path = l.substring(3).replaceAll(r'\', '/');
      file = all[path.substring(path.lastIndexOf('lib/'))] ??= <int, int>{};
    } else if (l.startsWith('DA:')) {
      final List<int> n =
          l.substring(3).split(',').take(2).map(int.parse).toList();
      file[n[0]] = (file[n[0]] ?? 0) + n[1];
    }
  }
}

void _jacoco(String report, void Function(String, int, Iterable<Object>) add) {
  for (final RegExpMatch f in RegExp(
    '<sourcefile name="([^"]+)">(.*?)</sourcefile>',
    dotAll: true,
  ).allMatches(report)) {
    final List<RegExpMatch> l = RegExp(r'<line nr="(\d+)" mi="\d+" ci="(\d+)"')
        .allMatches(f[2]!)
        .toList();
    add(f[1]!, l.length, <String>[
      for (final RegExpMatch m in l)
        if (m[2] == '0') m[1]!,
    ]);
  }
}

void _xccov(Object? report, void Function(String, int, Iterable<Object>) add) {
  final Map<String, Object?> r = report! as Map<String, Object?>;
  for (final Object? t in r['targets']! as List<Object?>) {
    for (final Object? f
        in (t! as Map<String, Object?>)['files']! as List<Object?>) {
      final Map<String, Object?> file = f! as Map<String, Object?>;
      final String path = file['path']! as String;
      // The plugin's own sources, not the example's or Flutter's.
      if (!RegExp(r'/(ios|macos)/\w+/Sources/').hasMatch(path)) continue;
      final int all = file['executableLines']! as int;
      final int run = file['coveredLines']! as int;
      add(file['name']! as String, all, <String>[
        if (run < all)
          for (final Object? g in file['functions']! as List<Object?>)
            if (g
                case {
                  'name': final String name,
                  'lineNumber': final int line,
                  'coveredLines': final int c,
                  'executableLines': final int e,
                } when c < e)
              '$line $name',
      ]);
    }
  }
}
