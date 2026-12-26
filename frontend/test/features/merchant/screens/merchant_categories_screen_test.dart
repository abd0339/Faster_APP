import 'package:faster_app/core/constants/api_constants.dart';
import 'package:faster_app/features/merchant/screens/merchant_categories_screen.dart';
import 'package:faster_app/shared/widgets/app_toast.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../../../helpers/fake_api.dart';

void main() {
  late FakeApi api;
  setUpAll(() => api = FakeApi.install());
  setUp(() {
    api.reset();
    mockSecureStorage();
  });
  tearDown(AppToast.debugReset);

  Future<void> open(WidgetTester tester) async {
    tester.view.physicalSize = const Size(1200, 2600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await tester
        .pumpWidget(const MaterialApp(home: MerchantCategoriesScreen()));
    await pumpFor(tester, const Duration(seconds: 1));
  }

  testWidgets(
      'a failed categories load shows an AppToast error, not a SnackBar, '
      'and does not look like an empty store', (tester) async {
    api.on('GET ${ApiConstants.categories}', null, status: 500);
    await open(tester);

    expect(find.byIcon(Icons.cancel_rounded), findsOneWidget);
    expect(find.byType(SnackBar), findsNothing);
    expect(find.byIcon(Icons.folder_open_rounded), findsNothing);
    expect(find.text('Retry'), findsOneWidget);

    await tester.pump(AppToast.displayDuration);
    await tester.pump();
  });

  // A folder icon instead of the decorative 🗂️ emoji.
  testWidgets('a store without categories sees the folder icon',
      (tester) async {
    api.on('GET ${ApiConstants.categories}', []);
    await open(tester);

    expect(find.byIcon(Icons.folder_open_rounded), findsOneWidget);
    expect(find.text('🗂️'), findsNothing);
    expect(find.text('Retry'), findsNothing);
  });
}
