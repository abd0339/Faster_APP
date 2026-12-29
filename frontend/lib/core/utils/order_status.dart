/// Whether the delivery place can still change: the server refuses it once
/// the driver has the goods.
bool canChangePlace(String? status) => const {
      'PENDING',
      'ACCEPTED',
      'PREPARING',
      'READY_FOR_PICKUP',
    }.contains(status);

/// Placed and not over yet.
bool isUnderway(String? status) =>
    canChangePlace(status) || status == 'PICKED_UP';

/// The way of an order, from the server's answer. Only a store prepares
/// something: a parcel and a ride never have those steps, so with them the
/// order would look stuck.
List<String> orderSteps(Map<String, dynamic>? order) => [
      'PENDING',
      'ACCEPTED',
      if (order?['orderType'] != 'MOBILITY' && order?['hasStore'] != false) ...[
        'PREPARING',
        'READY_FOR_PICKUP',
      ],
      'PICKED_UP',
      'DELIVERED',
    ];
