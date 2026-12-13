package com.huntertrip.tester

/** Validates inbound local-server characteristic requests without interpreting their payload. */
data class GattWriteDecision(val accepted: Boolean, val statusCode: Int, val reason: String) {
    fun responseStatus(responseNeeded: Boolean): Int? = if (responseNeeded) statusCode else null
}

object GattServerRequestPolicy {
    // Android BluetoothGatt response status values, kept numeric here to make policy JVM-testable.
    const val SUCCESS = 0
    const val WRITE_NOT_PERMITTED = 3
    const val REQUEST_NOT_SUPPORTED = 6
    const val INVALID_OFFSET = 7

    fun evaluate(characteristicUuid: String, offset: Int, preparedWrite: Boolean): GattWriteDecision = when {
        preparedWrite -> GattWriteDecision(false, REQUEST_NOT_SUPPORTED, "prepared_write_not_accumulated")
        !characteristicUuid.equals(PacketEncoder.CHARACTERISTIC, ignoreCase = true) -> GattWriteDecision(false, WRITE_NOT_PERMITTED, "unexpected_characteristic")
        offset != 0 -> GattWriteDecision(false, INVALID_OFFSET, "nonzero_offset")
        else -> GattWriteDecision(true, SUCCESS, "accepted_without_decoding")
    }

    fun observationEvent(
        sessionId: String, generation: Long, peerAddress: String?, peerName: String?, characteristicUuid: String,
        instanceId: Int, requestId: Int, offset: Int, responseNeeded: Boolean, preparedWrite: Boolean, payload: ByteArray
    ): ObservationEventInput {
        val bytes = payload.copyOf()
        val decision = evaluate(characteristicUuid, offset, preparedWrite)
        return ObservationEventInput(
            ObservationRole.LOCAL_SERVER, "SERVER_WRITE_REQUEST_RECEIVED", sessionId, generation, peerAddress, peerName,
            decision.statusCode, if (decision.accepted) "Write request captured; payload not decoded" else "Write request rejected: ${decision.reason}",
            mapOf("characteristic_uuid" to characteristicUuid, "characteristic_instance_id" to instanceId.toString(),
                "request_id" to requestId.toString(), "offset" to offset.toString(), "response_needed" to responseNeeded.toString(),
                "prepared_write" to preparedWrite.toString(), "payload_length" to bytes.size.toString(), "accepted" to decision.accepted.toString(),
                "reason" to decision.reason), bytes
        )
    }
}
