import 'package:flutter/material.dart';
import '../../core/constants/app_colors.dart';
import '../../core/constants/app_text_styles.dart';

class StatusBadge extends StatelessWidget {
  final String status;
  final double fontSize;

  const StatusBadge({
    super.key,
    required this.status,
    this.fontSize = 11,
    this.isRide = false,
  });

  /// When true the labels use ride wording. A passenger trip has no
  /// "Preparing" stage and the customer isn't cargo, so "Delivered"
  /// and "On the way" read wrongly. Defaults to false so every
  /// existing usage keeps its delivery wording unchanged.
  final bool isRide;

  Color get _color => colorOf(status);

  static Color colorOf(String status) {
    switch (status.toUpperCase()) {
      case 'PENDING':
        return AppColors.pending;
      case 'ACCEPTED':
        return AppColors.accepted;
      case 'PREPARING':
        return AppColors.preparing;
      case 'READY_FOR_PICKUP':
        return AppColors.readyPickup;
      case 'PICKED_UP':
        return AppColors.pickedUp;
      case 'DELIVERED':
        return AppColors.delivered;
      case 'CANCELLED':
        return AppColors.cancelled;
      case 'DISPUTED':
        return AppColors.disputed;
      case 'ONLINE':
        return AppColors.accent;
      case 'OFFLINE':
        return AppColors.textHint;
      default:
        return AppColors.textSecondary;
    }
  }

  String get _label {
    if (isRide) {
      switch (status.toUpperCase()) {
        case 'PENDING':
          return 'Ride requested';
        case 'ACCEPTED':
          return 'Driver assigned';
        case 'PICKED_UP':
          return 'On the way';
        case 'DELIVERED':
          return 'Arrived';
        case 'CANCELLED':
          return 'Cancelled';
        case 'DISPUTED':
          return 'Disputed';
      }
      // PREPARING / READY_FOR_PICKUP never occur on a ride, so any
      // other value falls through to the shared labels below.
    }
    switch (status.toUpperCase()) {
      case 'PENDING':
        return 'Pending';
      case 'ACCEPTED':
        return 'Accepted';
      case 'PREPARING':
        return 'Preparing';
      case 'READY_FOR_PICKUP':
        return 'Ready';
      case 'PICKED_UP':
        return 'On the way';
      case 'DELIVERED':
        return 'Delivered';
      case 'CANCELLED':
        return 'Cancelled';
      case 'DISPUTED':
        return 'Disputed';
      case 'ONLINE':
        return 'Online';
      case 'OFFLINE':
        return 'Offline';
      default:
        return status;
    }
  }

  IconData get _icon {
    switch (status.toUpperCase()) {
      case 'PENDING':
        return Icons.schedule_rounded;
      case 'ACCEPTED':
        return Icons.check_circle_rounded;
      case 'PREPARING':
        return Icons.restaurant_rounded;
      case 'READY_FOR_PICKUP':
        return Icons.inventory_2_rounded;
      case 'PICKED_UP':
        return isRide ? Icons.directions_bike_rounded : Icons.local_shipping_rounded;
      case 'DELIVERED':
        return Icons.check_circle_rounded;
      case 'CANCELLED':
        return Icons.cancel_rounded;
      case 'DISPUTED':
        return Icons.report_problem_rounded;
      case 'ONLINE':
        return Icons.circle;
      case 'OFFLINE':
        return Icons.circle_outlined;
      default:
        return Icons.circle_outlined;
    }
  }

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(
        horizontal: 10,
        vertical: 4,
      ),
      decoration: BoxDecoration(
        color: _color.withValues(alpha: 0.15),
        borderRadius: BorderRadius.circular(20),
        border: Border.all(
          color: _color.withValues(alpha: 0.4),
          width: 1,
        ),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(_icon, size: fontSize + 2, color: _color),
          const SizedBox(width: 4),
          Text(
            _label,
            style: AppTextStyles.caption.copyWith(
              color: _color,
              fontSize: fontSize,
              fontWeight: FontWeight.w600,
            ),
          ),
        ],
      ),
    );
  }
}
