/// Answers of the server for the Stores page, in full.
Map<String, Object?> storeJson({
  int id = 7,
  String name = 'Corner Bakery',
  bool isOpen = true,
  String? offerLabel,
  double? rating = 4.6,
}) =>
    {
      'id': id,
      'name': name,
      'photoUrl': null,
      'coverUrl': null,
      'description': 'Fresh Lebanese bread, baked every morning',
      'isOpen': isOpen,
      'rating': rating,
      'ratingCount': rating == null ? 0 : 12,
      'minutesFrom': 20,
      'minutesTo': 30,
      'isNew': true,
      'freeDelivery': true,
      'offerLabel': offerLabel,
      'offerCount': offerLabel == null ? 0 : 1,
      'tooFar': false,
    };

/// One burger and two colas for $10.50 instead of $14.00.
Map<String, Object?> comboJson({Map<String, Object?>? store}) => {
      'id': 9,
      'title': 'Lunch box',
      'description': 'For a hungry afternoon',
      'imageUrl': null,
      'offerType': 'PERCENTAGE',
      'discountPercent': 25.0,
      'label': '25% OFF',
      'combo': true,
      'items': [
        {'id': 1, 'name': 'Burger', 'quantity': 1, 'price': 10.0},
        {'id': 2, 'name': 'Cola', 'quantity': 2, 'price': 2.0},
      ],
      'categories': [],
      'normalPrice': 14.0,
      'offerPrice': 10.5,
      'endDate': '2027-01-31T23:59:59',
      'prepMinutes': 15,
      'store': store ?? storeJson(offerLabel: 'COMBO DEAL'),
    };

/// 20% off one item.
Map<String, Object?> itemOfferJson({Map<String, Object?>? store}) => {
      'id': 10,
      'title': 'Burger week',
      'offerType': 'PERCENTAGE',
      'discountPercent': 20.0,
      'label': '20% OFF',
      'combo': false,
      'items': [
        {
          'id': 1,
          'name': 'Burger',
          'quantity': 1,
          'price': 10.0,
          'offerPrice': 8.0
        },
      ],
      'categories': [],
      'prepMinutes': 15,
      'store': store ?? storeJson(),
    };

Map<String, Object?> browseJson({
  List<Object?> offers = const [],
  List<Object?> stores = const [],
  List<Object?> categories = const [],
  List<Object?> items = const [],
}) =>
    {
      'offers': offers,
      'stores': stores,
      'categories': categories,
      'items': items,
    };

final menuJson = {
  'menu': [
    {
      'id': 1,
      'name': 'Burgers',
      'icon': '',
      'items': [
        {
          'id': 1,
          'name': 'Burger',
          'description': 'With cheese, tomatoes and our own sauce',
          'price': 10.0,
          'isAvailable': true
        },
      ]
    },
    {
      'id': 2,
      'name': 'Drinks',
      'icon': '',
      'items': [
        {'id': 2, 'name': 'Cola', 'price': 2.0, 'isAvailable': true},
      ]
    },
  ],
};

Map<String, Object?> detailsJson(
        {Map<String, Object?>? store, List<Object?>? offers}) =>
    {
      'store': store ?? storeJson(offerLabel: 'COMBO DEAL'),
      'offers': offers ?? [comboJson(), itemOfferJson()],
      'popularItemIds': [2],
      'address': 'Hamra Main Street, next to the old pharmacy, Beirut',
      'latitude': 33.89,
      'longitude': 35.5,
      'openingText': 'Open until 23:00',
      'hours': [
        {
          'dayOfWeek': 'MONDAY',
          'openTime': '09:00:00',
          'closeTime': '23:00:00',
          'isClosed': false
        },
      ],
      'stars': [9, 2, 1, 0, 0],
      'reviews': [
        {
          'id': 31,
          'author': 'Rana K.',
          'stars': 5,
          'text': 'The best burger in Hamra.',
          'createdAt': '2026-12-20T18:00:00',
          'mine': false
        },
      ],
    };
