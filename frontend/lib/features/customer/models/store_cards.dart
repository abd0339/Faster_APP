/// A store in the list of stores, as the server describes it.
class StoreSummary {
  final int id;
  final String name;
  final String? photoUrl;
  final String? coverUrl;
  final String? description;
  final bool isOpen;
  final double? rating;
  final int ratingCount;
  final int minutesFrom;
  final int minutesTo;
  final bool isNew;
  final bool freeDelivery;
  final String? offerLabel;
  final bool tooFar;

  StoreSummary.fromJson(Map<String, dynamic> json)
      : id = json['id'] as int,
        name = json['name'] as String? ?? 'Store',
        photoUrl = json['photoUrl'] as String?,
        coverUrl = json['coverUrl'] as String?,
        description = json['description'] as String?,
        isOpen = json['isOpen'] == true,
        rating = (json['rating'] as num?)?.toDouble(),
        ratingCount = (json['ratingCount'] as num?)?.toInt() ?? 0,
        minutesFrom = (json['minutesFrom'] as num?)?.toInt() ?? 0,
        minutesTo = (json['minutesTo'] as num?)?.toInt() ?? 0,
        isNew = json['isNew'] == true,
        freeDelivery = json['freeDelivery'] == true,
        offerLabel = json['offerLabel'] as String?,
        tooFar = json['tooFar'] == true;

  String get time => '$minutesFrom–$minutesTo min';
}

/// One item of an offer.
class OfferPart {
  final int id;
  final String name;
  final int quantity;
  final double price;

  /// Of one piece; null when it has no price of its own in the offer.
  final double? offerPrice;
  final String? imageUrl;

  OfferPart.fromJson(Map<String, dynamic> json)
      : id = json['id'] as int,
        name = json['name'] as String? ?? '',
        quantity = (json['quantity'] as num?)?.toInt() ?? 1,
        price = (json['price'] as num?)?.toDouble() ?? 0,
        offerPrice = (json['offerPrice'] as num?)?.toDouble(),
        imageUrl = json['imageUrl'] as String?;
}

/// An offer of a store with what a customer wants to know about it.
class StoreOffer {
  final int id;
  final String title;
  final String? description;
  final String? imageUrl;
  final String label;
  final String type;
  final double discount;

  /// These items together, in these numbers.
  final bool isCombo;
  final List<OfferPart> items;
  final List<String> categories;
  final double? normalPrice;
  final double? offerPrice;
  final DateTime? endDate;
  final int prepMinutes;
  final StoreSummary store;

  StoreOffer.fromJson(Map<String, dynamic> json)
      : id = json['id'] as int,
        title = json['title'] as String? ?? 'Offer',
        description = json['description'] as String?,
        imageUrl = json['imageUrl'] as String?,
        label = json['label'] as String? ?? 'OFFER',
        type = json['offerType'] as String? ?? '',
        discount = (json['discountPercent'] as num?)?.toDouble() ?? 0,
        isCombo = json['combo'] == true,
        items = [
          for (final part in json['items'] as List? ?? const [])
            OfferPart.fromJson(part as Map<String, dynamic>)
        ],
        categories = [
          for (final name in json['categories'] as List? ?? const []) '$name'
        ],
        normalPrice = (json['normalPrice'] as num?)?.toDouble(),
        offerPrice = (json['offerPrice'] as num?)?.toDouble(),
        endDate = DateTime.tryParse('${json['endDate']}'),
        prepMinutes = (json['prepMinutes'] as num?)?.toInt() ?? 0,
        store = StoreSummary.fromJson(json['store'] as Map<String, dynamic>);

  /// The item an offer on single items makes the cheapest.
  OfferPart? get cheapest {
    final reduced = items.where((i) => !isCombo && i.offerPrice != null);
    return reduced.isEmpty
        ? null
        : reduced.reduce((a, b) => b.offerPrice! < a.offerPrice! ? b : a);
  }

  bool get isForWholeStore => items.isEmpty && categories.isEmpty;

  /// "1 × Burger, 2 × Cola", or what the offer is for.
  String get contents => isCombo
      ? items.map((i) => '${i.quantity} × ${i.name}').join(', ')
      : items.isNotEmpty
          ? items.map((i) => i.name).join(', ')
          : categories.isNotEmpty
              ? categories.join(', ')
              : 'On the whole menu';

  /// Whether this offer counts for a single item of the menu.
  bool covers(int itemId, String category) =>
      !isCombo &&
      (isForWholeStore ||
          items.any((i) => i.id == itemId) ||
          categories.contains(category));
}
