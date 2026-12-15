import { describe, expect, it, vi } from "vitest";

vi.mock("@/lib/db", () => ({ prisma: {} }));

import {
  cleanAdminSelfMode,
  cleanMergeWindowMinutes,
  cleanMinVisitMinutes,
  phonePolicy,
} from "../src/lib/policy";
import { DEFAULT_RULES } from "../src/lib/visit-calculator";

describe("short visit rules validation", () => {
  it("accepts a minimum visit length from 1 to 30 and ignores the rest", () => {
    expect(cleanMinVisitMinutes(1)).toBe(1);
    expect(cleanMinVisitMinutes(30)).toBe(30);
    expect(cleanMinVisitMinutes(5.9)).toBe(5);
    expect(cleanMinVisitMinutes(0)).toBeNull();
    expect(cleanMinVisitMinutes(31)).toBeNull();
    expect(cleanMinVisitMinutes(Number.NaN)).toBeNull();
    expect(cleanMinVisitMinutes(undefined)).toBeNull();
  });

  it("accepts a merge window from 0 to 120 and ignores the rest", () => {
    expect(cleanMergeWindowMinutes(0)).toBe(0);
    expect(cleanMergeWindowMinutes(120)).toBe(120);
    expect(cleanMergeWindowMinutes(-1)).toBeNull();
    expect(cleanMergeWindowMinutes(121)).toBeNull();
    expect(cleanMergeWindowMinutes(undefined)).toBeNull();
  });

  it("accepts only auto and another_admin for admins' own corrections", () => {
    expect(cleanAdminSelfMode("auto")).toBe("auto");
    expect(cleanAdminSelfMode("another_admin")).toBe("another_admin");
    expect(cleanAdminSelfMode("never")).toBeNull();
    expect(cleanAdminSelfMode(undefined)).toBeNull();
  });

  it("defaults to 5 and 15 minutes and auto", () => {
    expect(DEFAULT_RULES.minVisitMinutes).toBe(5);
    expect(DEFAULT_RULES.mergeWindowMinutes).toBe(15);
    expect(DEFAULT_RULES.adminSelfMode).toBe("auto");
  });

  it("sends the two clean-up numbers to the phone and never adminSelfMode", () => {
    const sent = phonePolicy({ ...DEFAULT_RULES, adminSelfMode: "another_admin" });
    expect(sent.minVisitMinutes).toBe(5);
    expect(sent.mergeWindowMinutes).toBe(15);
    expect("adminSelfMode" in sent).toBe(false);
  });
});
