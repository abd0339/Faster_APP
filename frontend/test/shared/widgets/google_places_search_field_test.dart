import 'dart:async';

import 'package:faster_app/shared/widgets/google_places_search_field.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../../helpers/fake_api.dart';

/// A form as the app builds it: it keeps the point the field reports.
class _Form extends StatefulWidget {
  const _Form(this.address);
  final TextEditingController address;

  @override
  State<_Form> createState() => _FormState();
}

class _FormState extends State<_Form> {
  double? lat, lng;

  void useGps(double newLat, double newLng) => setState(() {
        lat = newLat;
        lng = newLng;
      });

  @override
  Widget build(BuildContext context) => Scaffold(
        body: GooglePlacesSearchField(
          hint: 'Where to?',
          label: 'Address',
          controller: widget.address,
          initialLat: lat,
          initialLng: lng,
          onPlaceSelected: (place) => setState(() {
            lat = place.lat;
            lng = place.lng;
          }),
        ),
      );
}

void main() {
  late FakeApi api;
  setUpAll(() => api = FakeApi.install());

  Map<String, dynamic> place(double lat, String address) => {
        'result': {
          'formatted_address': address,
          'geometry': {
            'location': {'lat': lat, 'lng': 35.65}
          }
        }
      };

  setUp(() {
    api.reset();
    mockSecureStorage();
    api.on('GET /api/places/autocomplete', {
      'predictions': [
        {'description': 'Byblos Castle, Byblos', 'place_id': 'castle'},
        {'description': 'Batroun', 'place_id': 'batroun'},
      ]
    });
    api.onCall(
        'GET /api/places/details',
        (call) => (
              200,
              call.uri.queryParameters['placeId'] == 'castle'
                  ? place(34.12, 'Byblos Castle, Byblos')
                  : place(34.25, 'Batroun')
            ));
  });

  late TextEditingController address;
  _FormState form(WidgetTester tester) => tester.state(find.byType(_Form));

  Future<void> choose(WidgetTester tester, String name) async {
    await tester.enterText(find.byType(TextField), name.substring(0, 4));
    await pumpFor(tester, const Duration(milliseconds: 600));
    await tester.tap(find.text(name));
    await pumpFor(tester, const Duration(milliseconds: 200));
  }

  Future<void> open(WidgetTester tester) async {
    address = TextEditingController();
    addTearDown(address.dispose);
    await tester.pumpWidget(MaterialApp(home: _Form(address)));
  }

  // The ride went to the castle although the screen said "Tripoli old souk".
  testWidgets('typing another address forgets the chosen place',
      (tester) async {
    await open(tester);
    await choose(tester, 'Byblos Castle, Byblos');
    expect(form(tester).lat, 34.12);

    await tester.enterText(find.byType(TextField), 'Tripoli old souk');
    await pumpFor(tester, const Duration(milliseconds: 600));
    expect(form(tester).lat, isNull);
    expect(address.text, 'Tripoli old souk');
  });

  testWidgets('adding a floor keeps the chosen place', (tester) async {
    await open(tester);
    await choose(tester, 'Byblos Castle, Byblos');
    await tester.enterText(
        find.byType(TextField), 'Byblos Castle, Byblos, 3rd floor');
    await pumpFor(tester, const Duration(milliseconds: 600));
    expect(form(tester).lat, 34.12);
  });

  testWidgets('X forgets the chosen place', (tester) async {
    await open(tester);
    await choose(tester, 'Byblos Castle, Byblos');
    await tester.tap(find.byIcon(Icons.clear_rounded));
    await pumpFor(tester, const Duration(milliseconds: 200));
    expect(form(tester).lat, isNull);
  });

  testWidgets('a point set by GPS is forgotten when another address is typed',
      (tester) async {
    await open(tester);
    form(tester).useGps(33.89, 35.5);
    address.text = 'Hamra, Beirut';
    await tester.pump();

    await tester.showKeyboard(find.byType(TextField));
    await tester.enterText(find.byType(TextField), 'Hamra, Beirut, 3rd floor');
    await tester.pump();
    expect(form(tester).lat, 33.89);

    await tester.enterText(find.byType(TextField), 'My sister, Byblos');
    await pumpFor(tester, const Duration(milliseconds: 600));
    expect(form(tester).lat, isNull);
  });

  testWidgets('while a new choice loads, the old point is not used',
      (tester) async {
    await open(tester);
    await choose(tester, 'Byblos Castle, Byblos');
    final slow = Completer<(int, Object?)>();
    api.onCall('GET /api/places/details', (_) => slow.future);
    await choose(tester, 'Batroun');
    expect(form(tester).lat, isNull);

    // Typed over before the answer came: that answer is not wanted anymore.
    await tester.enterText(find.byType(TextField), 'Tripoli');
    slow.complete((200, place(34.25, 'Batroun')));
    await pumpFor(tester, const Duration(milliseconds: 600));
    expect(form(tester).lat, isNull);
    expect(address.text, 'Tripoli');
  });
}
