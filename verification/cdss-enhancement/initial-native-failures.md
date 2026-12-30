# Native integration faults found and repaired

- Evidence fingerprint depended on JSON property order and numeric representation; canonical hashing fixes JSONB round trips.
- Outlook reload parsed normalized JSONB Maps as Java text; Map/List conversion now preserves stored JSON.
- Dialysis context bound java.time.Instant directly through JDBC; binding now uses java.sql.Timestamp.
- Assessment-specific report mapping omitted its audit resource ID; it now references the stored assessment.
- Original hash-matching XGBoost artifacts were unreadable in both environments; explicit legacy-specification replay repaired serialization with originals retained.
- Report download verification found synchronous blob URL revocation; the helper now delays revocation and validates PDF type/signature.

These are software faults, not clinical validation findings. Final execution status is in VERIFICATION_REPORT.md.
