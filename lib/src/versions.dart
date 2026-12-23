/// Whether version [a] is newer than [b]: number by number, so 1.10 is newer
/// than 1.9. What follows a "+" or a "-" does not count.
bool isNewer(String a, String b) {
  final List<int> x = _numbers(a);
  final List<int> y = _numbers(b);
  for (int i = 0; i < x.length || i < y.length; i++) {
    final int d = (i < x.length ? x[i] : 0) - (i < y.length ? y[i] : 0);
    if (d != 0) return d > 0;
  }
  return false;
}

List<int> _numbers(String v) => v
    .split(RegExp('[+-]'))
    .first
    .split('.')
    .map((String s) => int.tryParse(s) ?? 0)
    .toList();
