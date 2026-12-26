import 'package:faster_app/shared/widgets/app_toast.dart';
import 'package:faster_app/shared/widgets/paged_list.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../../helpers/fake_api.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  late FakeApi api;
  setUpAll(() => api = FakeApi.install());
  late PagedList list;

  // A server with the orders 1 to [newest].
  void serve(int newest) => api.onCall('GET /api/x', (call) {
        final query = call.uri.queryParameters;
        final before = int.parse(query['before'] ?? '${newest + 1}');
        final limit = int.parse(query['limit']!);
        return (
          200,
          [
            for (var id = before - 1; id > 0 && id >= before - limit; id--)
              {'id': id}
          ]
        );
      });

  setUp(() {
    api.reset();
    mockSecureStorage();
    list = PagedList('/api/x');
  });
  tearDown(AppToast.debugReset);

  List<int> ids() => [for (final row in list.items) (row as Map)['id'] as int];

  test('the newest come first, older ones on request', () async {
    serve(120);
    await list.refresh();
    expect(ids(), [for (var id = 120; id > 70; id--) id]);
    expect(list.count, '50+');

    await list.loadOlder();
    await list.loadOlder();
    expect(ids(), [for (var id = 120; id > 0; id--) id]);
    expect(list.count, '120');
  });

  test('a refresh keeps what was already opened', () async {
    serve(120);
    await list.refresh();
    await list.loadOlder();
    serve(121);
    await list.refresh();
    expect(ids().first, 121);
    expect(ids(), hasLength(100));
    expect(list.hasMore, isTrue);
  });

  test('an older answer does not replace a newer one', () async {
    var call = 0;
    api.onCall('GET /api/x', (_) async {
      if (++call == 1) {
        await Future<void>.delayed(const Duration(milliseconds: 50));
        return (200, []);
      }
      return (
        200,
        [
          {'id': 1}
        ]
      );
    });
    await Future.wait([list.refresh(), list.refresh()]);
    expect(ids(), [1]);
  });

  testWidgets('a failed load says so and can be tried again', (tester) async {
    serve(60);
    await tester.runAsync(list.refresh);
    api.on('GET /api/x', {'message': 'down'}, status: 500);
    await tester.pumpWidget(MaterialApp(
        home: Scaffold(body: ShowOlderButton(list: list, onLoaded: () {}))));
    await tester.tap(find.text('Show older'));
    await pumpFor(tester, const Duration(milliseconds: 500));
    expect(ids(), hasLength(50));

    serve(60);
    await tester.tap(find.text('Show older'));
    await pumpFor(tester, const Duration(milliseconds: 500));
    expect(ids(), hasLength(60));
    await tester.pump(AppToast.displayDuration);
  });
}
