package com.chargeguard.domain.policy

import com.chargeguard.domain.model.GuardConstants
import com.chargeguard.domain.model.Tier

/** 档位公式（03 文档 §3）：level > threshold → null；≤5 → T5；≤10 → T10；其余 T30 */
object TierPolicy {
    fun tierFor(level: Int, threshold: Int): Tier? {
        if (level < 0) return null
        if (level > threshold) return null
        return when {
            level <= Tier.T5.ceilingLevel -> Tier.T5
            level <= Tier.T10.ceilingLevel -> Tier.T10
            else -> Tier.T30
        }
    }

    /** 未知电量哨兵值透传（供调用方比较，避免各处写裸 -1） */
    fun isUnknown(level: Int): Boolean = level == GuardConstants.LEVEL_UNKNOWN
}