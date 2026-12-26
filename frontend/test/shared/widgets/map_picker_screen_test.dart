import 'package:faster_app/shared/widgets/map_picker_screen.dart';
import 'package:flutter/material.dart';
import 'package:flutter_map/flutter_map.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:latlong2/latlong.dart';

import '../../helpers/fake_api.dart';

void main() {
  setUpAll(FakeApi.install);

  // The place that is sent is the middle of the map. The tip of the pin was
  // 34 pixels lower: some 80 metres away from the house people pointed at.
  testWidgets('the tip of the pin is on the place that is chosen',
      (tester) async {
    MapPickResult? picked;
    await tester.pumpWidget(MaterialApp(
      home: Builder(
        builder: (context) => TextButton(
          onPressed: () async => picked = await Navigator.push(
            context,
            MaterialPageRoute<MapPickResult>(
              builder: (_) => const MapPickerScreen(
                title: 'Place',
                initialLocation: LatLng(33.8938, 35.5018),
              ),
            ),
          ),
          child: const Text('open'),
        ),
      ),
    ));
    await tester.tap(find.text('open'));
    await pumpFor(tester, const Duration(seconds: 2));

    final tip = tester.getRect(find.byKey(const Key('map-pin'))).bottomCenter;
    final middle = tester.getCenter(find.byType(FlutterMap));
    expect((tip - middle).distance, lessThan(1));

    // Dragging works on the pin too, and moves the chosen place.
    await tester.drag(find.byType(FlutterMap), const Offset(0, 100));
    await pumpFor(tester, const Duration(seconds: 2));
    await tester.tap(find.textContaining('Confirm'));
    await pumpFor(tester, const Duration(seconds: 1));
    expect(picked!.lat, greaterThan(33.8938));
  });
}
