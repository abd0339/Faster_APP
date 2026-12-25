/// Whether the delivery place can still change: the server refuses it once
/// the driver has the goods.
bool canChangePlace(String? status) => const {
      'PENDING',
      'ACCEPTED',
      'PREPARING',
      'READY_FOR_PICKUP',
    }.contains(status);
