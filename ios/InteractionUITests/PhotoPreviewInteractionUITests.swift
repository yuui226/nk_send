import XCTest

@MainActor
final class PhotoPreviewInteractionUITests: XCTestCase {
    func testDateGroupsCanCollapseAndRevealTheirOriginalCellsRepeatedly() {
        continueAfterFailure = false
        let app = launchHoldFixture(["--date-group-motion-fixture"])
        defer { app.terminate() }
        let date = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "photo-date-")).firstMatch
        XCTAssertTrue(date.waitForExistence(timeout: 5))
        let cells = app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH %@", "photo-cell-"))
        XCTAssertTrue(cells.firstMatch.waitForExistence(timeout: 5))
        let identity = cells.firstMatch.identifier
        let cell = app.descendants(matching: .any).matching(identifier: identity).firstMatch
        let nextDate = app.buttons["photo-date-20261015"]
        var closedPosition: CGFloat?
        for _ in 0..<2 {
            date.tap()
            let hidden = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in !cell.exists }, object: nil)
            XCTAssertEqual(XCTWaiter.wait(for: [hidden], timeout: 5), .completed)
            XCTAssertTrue(nextDate.waitForExistence(timeout: 5))
            XCTAssertTrue(nextDate.isHittable)
            if let closedPosition { XCTAssertEqual(nextDate.frame.minY, closedPosition, accuracy: 1) }
            else { closedPosition = nextDate.frame.minY }
            date.tap()
            XCTAssertTrue(cell.waitForExistence(timeout: 5))
        }
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = "date-group-restored"; shot.lifetime = .keepAlways; add(shot)
    }

    func testHeaderButtonsKeepTheirSlotsAcrossDisconnectQueueAndReconnect() throws {
        continueAfterFailure = false
        let app = launchHoldFixture()
        defer { app.terminate(); XCUIDevice.shared.orientation = .portrait }
        let signal = app.descendants(matching: .any).matching(identifier: "photo-list-signal").firstMatch
        let settings = app.buttons["popup-trigger-settings"]
        let filter = app.buttons["popup-trigger-filter"]
        let queue = app.buttons["workspace-queue-open"]
        XCTAssertTrue(signal.waitForExistence(timeout: 5))
        let initialSettings = settings.frame
        let initialFilter = filter.frame
        let initialQueueRight = queue.frame.maxX
        func capture(_ name: String) {
            let shot = XCTAttachment(screenshot: app.screenshot())
            shot.name = name; shot.lifetime = .keepAlways; add(shot)
        }
        func verifyList() {
            XCTAssertEqual(settings.frame.minX, initialSettings.minX, accuracy: 1)
            XCTAssertEqual(filter.frame.minX, initialFilter.minX, accuracy: 1)
            XCTAssertEqual(signal.frame.midX, settings.frame.maxX + 28, accuracy: 2)
            XCTAssertEqual(signal.frame.midY, settings.frame.midY, accuracy: 1)
            XCTAssertLessThan(filter.frame.maxX + 8, queue.frame.minX)
            XCTAssertEqual(queue.frame.maxX, initialQueueRight, accuracy: 1)
        }
        verifyList()
        app.buttons["admission-connection"].tap()
        let offline = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label == %@", "Reconnect"),
                                                object: app.buttons["admission-connection"])
        XCTAssertEqual(XCTWaiter.wait(for: [offline], timeout: 5), .completed)
        capture("signal-offline-list")
        verifyList()
        for _ in 0..<2 {
            queue.tap()
            let back = app.buttons["workspace-queue-back"]
            XCTAssertTrue(back.waitForExistence(timeout: 3))
            // Wait for the fixed header's existing 100+200ms entrance.
            let ready = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
                abs(signal.frame.midX - back.frame.maxX - 28) < 2
            }, object: nil)
            XCTAssertEqual(XCTWaiter.wait(for: [ready], timeout: 3), .completed)
            XCTAssertFalse(queue.exists, "The empty queue page intentionally hides its queue capsule")
            capture("signal-offline-queue")
            back.tap()
            XCTAssertTrue(settings.waitForExistence(timeout: 3))
            verifyList()
        }
        app.buttons["admission-connection"].tap()
        XCTAssertTrue(app.buttons["admission-connection"].waitForExistence(timeout: 3))
        verifyList()
        capture("signal-reconnected-list")
    }

    private struct HoldEvent: Decodable {
        let event: String
        let milliseconds: Int64
    }

    private func launchHoldFixture(_ arguments: [String] = []) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = ["--list-admission-ui-test", "--photo-preview-ui-test", "--photo-hold-trace",
            "-AppleLanguages", "(en)", "-AppleLocale", "en_US", "-app_language", "en", "-haptics_enabled", "YES",
            "-photo_loading_range_days", "0"] + arguments
        app.launch()
        XCTAssertTrue(app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "enqueue-day-")).firstMatch.waitForExistence(timeout: 10))
        return app
    }

    private func firstGridCenter(_ app: XCUIApplication) -> XCUICoordinate {
        // The thumbnail's Image AX node can report an empty frame while
        // replacing its placeholder. Target the actual first grid square
        // below the measured date row, using the production 3-column grid.
        let header = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "enqueue-day-")).firstMatch.frame
        let side = (app.frame.width - 24 - 12) / 3
        return app.coordinate(withNormalizedOffset: .zero)
            .withOffset(CGVector(dx: 12 + side / 2, dy: header.maxY + 10 + side / 2))
    }

    private func readHoldTrace(_ app: XCUIApplication, name: String) throws -> [HoldEvent] {
        app.buttons["read-trace"].tap()
        let json = try XCTUnwrap(app.staticTexts["interaction-trace"].value as? String)
        let attachment = XCTAttachment(string: json)
        attachment.name = name; attachment.lifetime = .keepAlways; add(attachment)
        return try JSONDecoder().decode([HoldEvent].self, from: Data(json.utf8))
    }

    func testWorkspaceQueueRoundTripKeepsScrollAndCapsuleAnchorThenMonitorReturns() throws {
        continueAfterFailure = false
        let app = launchHoldFixture(["--scroll-hold-fixture", "--defer-admission", "--all-local-admission"])
        defer { app.terminate() }
        firstGridCenter(app).tap()
        let pending = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label CONTAINS %@", "count=1;waiting=1"), object: app.staticTexts["admission-state"])
        XCTAssertEqual(XCTWaiter.wait(for: [pending], timeout: 5), .completed)
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.55, dy: 0.7))
            .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.55, dy: 0.35)))
        let cell = try XCTUnwrap(app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH %@", "photo-cell-")).allElementsBoundByIndex.first {
            $0.frame.midY > app.frame.height * 0.4 && $0.frame.midY < app.frame.height * 0.6
        })
        let identifier = cell.identifier, frame = cell.frame
        let pill = app.buttons["workspace-queue-open"]
        let rightEdge = pill.frame.maxX
        for _ in 0..<2 {
            pill.tap()
            XCTAssertTrue(app.buttons["workspace-queue-back"].waitForExistence(timeout: 3))
            let queueShot = XCTAttachment(screenshot: app.screenshot())
            queueShot.name = "queue-capsule-hidden"; queueShot.lifetime = .keepAlways; add(queueShot)
            let queueTree = XCTAttachment(string: app.debugDescription)
            queueTree.name = "queue-capsule-accessibility"; queueTree.lifetime = .keepAlways; add(queueTree)
            // XCTest can retain a clipped descendant's AX glyph bounds even
            // when its actual viewport is zero. Component tests assert that
            // width; here verify action revocation and the remaining control.
            XCTAssertFalse(pill.isEnabled)
            let start = app.buttons["Start transfers"]
            XCTAssertTrue(start.isEnabled)
            XCTAssertEqual(start.frame.maxX, rightEdge, accuracy: 1)
            app.buttons["workspace-queue-back"].tap()
            XCTAssertTrue(app.buttons["popup-trigger-settings"].waitForExistence(timeout: 3))
            let returned = app.descendants(matching: .any)[identifier].firstMatch
            XCTAssertEqual(returned.frame.minY, frame.minY, accuracy: 2)
            XCTAssertEqual(pill.frame.maxX, rightEdge, accuracy: 1)
        }
        // The hidden retained capsule must not intercept Start in the same
        // trailing slot. Use cached originals; this makes no camera request.
        pill.tap()
        XCTAssertTrue(app.buttons["workspace-queue-back"].waitForExistence(timeout: 3))
        app.buttons["Start transfers"].tap()
        let finished = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label CONTAINS %@", "done=1"),
                                                 object: app.staticTexts["admission-state"])
        XCTAssertEqual(XCTWaiter.wait(for: [finished], timeout: 5), .completed)
        app.buttons["workspace-queue-back"].tap()
        XCTAssertTrue(app.buttons["popup-trigger-settings"].waitForExistence(timeout: 3))
        // The off-top monitor affordance first expands, then enters monitor.
        func monitorEntry() throws -> XCUIElement {
            try XCTUnwrap(app.buttons.matching(identifier: "workspace-monitor-open").allElementsBoundByIndex.first { $0.isHittable })
        }
        try monitorEntry().tap()
        if !app.buttons["remote-monitor-back"].exists { try monitorEntry().tap() }
        XCTAssertTrue(app.buttons["remote-monitor-back"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["workspace-queue-open"].isHittable)
        let monitor = XCTAttachment(screenshot: app.screenshot())
        monitor.name = "workspace-monitor"; monitor.lifetime = .keepAlways; add(monitor)
        app.buttons["remote-monitor-back"].tap()
        XCTAssertTrue(app.buttons["popup-trigger-settings"].waitForExistence(timeout: 5))
        XCTAssertEqual(app.descendants(matching: .any)[identifier].firstMatch.frame.minY, frame.minY, accuracy: 2)
        let returned = XCTAttachment(screenshot: app.screenshot())
        returned.name = "workspace-files-returned"; returned.lifetime = .keepAlways; add(returned)
        let trace = try readHoldTrace(app, name: "workspace-page-updates")
        let starts = trace.enumerated().filter { $0.element.event.hasPrefix("workspace-") &&
            ($0.element.event.hasSuffix("-enter") || $0.element.event.hasSuffix("-exit")) }
        // Three queue round trips (including the Start-button check), then
        // one monitor round trip: no extra transition may start between them.
        XCTAssertEqual(starts.count, 8)
        for (index, start) in starts {
            let end = try XCTUnwrap(trace[(index + 1)...].firstIndex { $0.event.hasSuffix("-settled") })
            let updates = trace[(index + 1)..<end].filter { $0.event == "files-workspace-body" }.count
            XCTAssertLessThanOrEqual(updates, 6, "\(start.event): global geometry must not rebuild the whole grid every frame (\(updates))")
        }

    }

    func testColdMonitorEntryFrameTimingAndReturnAcrossFreshProcesses() throws {
        continueAfterFailure = false
        for run in 1...3 {
            let app = launchHoldFixture(["--scroll-hold-fixture", "--defer-admission", "--all-local-admission"])
            defer { app.terminate() }
            app.buttons["clear-trace"].tap()
            let entry = try XCTUnwrap(app.buttons.matching(identifier: "workspace-monitor-open")
                .allElementsBoundByIndex.first { $0.isHittable })
            entry.tap()
            XCTAssertTrue(app.buttons["remote-monitor-back"].waitForExistence(timeout: 5))
            XCTAssertFalse(app.buttons["workspace-queue-open"].isHittable)
            if run == 1 {
                let screenshot = XCTAttachment(screenshot: app.screenshot())
                screenshot.name = "cold-monitor-controls"; screenshot.lifetime = .keepAlways; add(screenshot)
            }
            app.buttons["remote-monitor-back"].tap()
            XCTAssertTrue(app.buttons["popup-trigger-settings"].waitForExistence(timeout: 5))
            let warmed = try XCTUnwrap(app.buttons.matching(identifier: "workspace-monitor-open")
                .allElementsBoundByIndex.first { $0.isHittable })
            warmed.tap()
            XCTAssertTrue(app.buttons["remote-monitor-back"].waitForExistence(timeout: 5))
            app.buttons["remote-monitor-back"].tap()
            let trace = try readHoldTrace(app, name: "cold-monitor-\(run)")
            XCTAssertEqual(trace.filter { $0.event == "monitor-owner-created" }.count, 2,
                "Exactly one owner per presentation, even when parent/list state refreshes")
            let start = try XCTUnwrap(trace.firstIndex { $0.event == "workspace-monitor-enter" })
            let end = try XCTUnwrap(trace[(start + 1)...].firstIndex { $0.event == "workspace-monitor-settled" })
            let frames = trace[start...end].filter { $0.event == "workspace-monitor-frame" }
            XCTAssertGreaterThan(frames.count, 3, "The real mounted page must render intermediate transition frames")
            let delays = zip([trace[start].milliseconds] + frames.map(\.milliseconds), frames.map(\.milliseconds))
                .map { $1 - $0 }
            let report = XCTAttachment(string: "first=\(try XCTUnwrap(delays.first))ms; gaps=\(delays); total=\(trace[end].milliseconds - trace[start].milliseconds)ms")
            report.name = "cold-monitor-timing-\(run)"; report.lifetime = .keepAlways; add(report)
        }
    }

    func testPhotoHoldStartsPreviewBeforeFingerLift() throws {
        continueAfterFailure = false
        for burst in [false, true] {
            let app = launchHoldFixture(burst ? ["--burst-admission"] : [])
            defer { app.terminate() }
            let cell = app.descendants(matching: .any)[burst ? "burst-image-701" : "photo-cell-702"].firstMatch
            XCTAssertTrue(cell.waitForExistence(timeout: 10))
            let center = firstGridCenter(app)
            app.buttons["clear-trace"].tap()
            center.press(forDuration: 1.2)
            let trace = try readHoldTrace(app, name: burst ? "burst-hold-timing" : "photo-hold-timing")
            let down = try XCTUnwrap(trace.first { $0.event == "touch-down" })
            let up = try XCTUnwrap(trace.first { $0.event == "touch-up" && $0.milliseconds > down.milliseconds })
            let hold = try XCTUnwrap(trace.first { $0.event == "photo-long-press" })
            let requested = try XCTUnwrap(trace.first { $0.event == "preview-request" })
            let appeared = try XCTUnwrap(trace.first { $0.event == "preview-appear" })
            XCTAssertLessThan(hold.milliseconds - down.milliseconds, 350, "Threshold must run from actual touch-down")
            XCTAssertLessThan(requested.milliseconds - down.milliseconds, 350,
                "Preview must be requested at recognition, including on older runtimes")
            XCTAssertLessThan(appeared.milliseconds, up.milliseconds)
            XCTAssertEqual(trace.filter { $0.event == "photo-long-press" }.count, 1)
            XCTAssertEqual(trace.filter { $0.event == "haptic-preview" }.count, 1)
            XCTAssertFalse(trace.contains { $0.event == "haptic-holdStarted" }, "Normal preview only confirms at recognition")
            XCTAssertTrue(app.staticTexts["admission-state"].label.contains("count=0"), "Releasing a preview hold must not also tap to enqueue")
        }
    }

    func testPhotoTapAndScrollDoNotAlsoRecognizeHold() throws {
        continueAfterFailure = false
        let app = launchHoldFixture(["--defer-admission", "--scroll-hold-fixture"])
        defer { app.terminate() }
        let center = firstGridCenter(app)
        center.tap()
        let queued = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label CONTAINS %@", "count=1;waiting=1"), object: app.staticTexts["admission-state"])
        XCTAssertEqual(XCTWaiter.wait(for: [queued], timeout: 5), .completed)
        XCTAssertFalse(app.staticTexts["preview-state"].exists)
        app.buttons["clear-trace"].tap()
        let day = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "enqueue-day-")).firstMatch
        let dayY = day.frame.minY
        center.press(forDuration: 0.03, thenDragTo: center.withOffset(CGVector(dx: 0, dy: -150)))
        XCTAssertLessThan(day.frame.minY, dayY - 60, "The grid must move during the cancelled hold")
        let trace = try readHoldTrace(app, name: "photo-scroll-cancels-hold")
        XCTAssertFalse(trace.contains { $0.event == "photo-long-press" })
        XCTAssertFalse(app.staticTexts["preview-state"].exists)
        XCTAssertTrue(app.staticTexts["admission-state"].label.contains("count=1;waiting=1"))
        XCTAssertTrue(trace.contains { $0.event == "photo-scroll" }, "The list must actually scroll")
    }

    func testSwappedTapPreviewAndHoldTransferRemainExclusive() throws {
        continueAfterFailure = false
        for hold in [false, true] {
            let app = launchHoldFixture(["--defer-admission", "--preview-admission"])
            defer { app.terminate() }
            let center = firstGridCenter(app)
            app.buttons["clear-trace"].tap()
            if hold { center.press(forDuration: 0.32) } else { center.tap() }
            let trace = try readHoldTrace(app, name: hold ? "photo-hold-transfer" : "photo-tap-preview")
            if hold {
                XCTAssertTrue(app.staticTexts["admission-state"].label.contains("count=1;waiting=1"))
                XCTAssertFalse(trace.contains { $0.event == "preview-request" })
                XCTAssertEqual(trace.filter { $0.event == "photo-long-press" }.count, 1)
                XCTAssertEqual(trace.filter { $0.event == "haptic-enqueue" }.count, 1)
                let began = try XCTUnwrap(trace.first { $0.event == "haptic-holdStarted" })
                let confirmed = try XCTUnwrap(trace.first { $0.event == "haptic-enqueue" })
                XCTAssertGreaterThan(confirmed.milliseconds - began.milliseconds, 100, "Anticipation must precede recognition")
                XCTAssertTrue(trace.contains { $0.event == "haptic-holdCancelled" })
                XCTAssertFalse(trace.contains { $0.event == "haptic-holdCompleted" }, "Enqueue is the sole confirmation")
            } else {
                XCTAssertTrue(app.staticTexts["preview-state"].exists)
                XCTAssertTrue(app.staticTexts["admission-state"].label.contains("count=0"))
                XCTAssertFalse(trace.contains { $0.event == "photo-long-press" })
                XCTAssertEqual(trace.filter { $0.event == "preview-request" }.count, 1)
            }
        }
    }

    func testReversePhotoScrollCancelsHapticHoldWithoutEnqueue() throws {
        continueAfterFailure = false
        let app = launchHoldFixture(["--defer-admission", "--preview-admission", "--scroll-hold-fixture"])
        defer { app.terminate() }
        let center = firstGridCenter(app)
        app.buttons["clear-trace"].tap()
        let day = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "enqueue-day-")).firstMatch
        let dayY = day.frame.minY
        center.press(forDuration: 0.06, thenDragTo: center.withOffset(CGVector(dx: 0, dy: -150)))
        XCTAssertLessThan(day.frame.minY, dayY - 60, "The grid must move during the cancelled transfer hold")
        let trace = try readHoldTrace(app, name: "reverse-scroll-haptic-cancel")
        XCTAssertTrue(trace.contains { $0.event == "haptic-holdStarted" })
        XCTAssertTrue(trace.contains { $0.event == "haptic-holdCancelled" })
        XCTAssertFalse(trace.contains { $0.event == "haptic-enqueue" || $0.event == "haptic-preview" })
        XCTAssertFalse(trace.contains { $0.event == "photo-long-press" })
        XCTAssertTrue(trace.contains { $0.event == "photo-scroll" })
        XCTAssertTrue(app.staticTexts["admission-state"].label.contains("count=0"))
    }

    func testPhotoTapAfterRecognizedHoldStartsAFreshInteraction() throws {
        continueAfterFailure = false
        let app = launchHoldFixture(["--defer-admission", "--preview-admission"])
        defer { app.terminate() }
        let center = firstGridCenter(app)
        center.press(forDuration: 0.32)
        let queued = XCTNSPredicateExpectation(predicate:
            NSPredicate(format: "label CONTAINS %@", "count=1;waiting=1"),
            object: app.staticTexts["admission-state"])
        XCTAssertEqual(XCTWaiter.wait(for: [queued], timeout: 5), .completed)
        XCTAssertFalse(app.staticTexts["preview-state"].exists)
        app.buttons["clear-trace"].tap()
        center.tap()
        XCTAssertTrue(app.staticTexts["preview-state"].waitForExistence(timeout: 5))
        let trace = try readHoldTrace(app, name: "photo-tap-after-hold")
        XCTAssertEqual(trace.filter { $0.event == "preview-request" }.count, 1)
        XCTAssertFalse(trace.contains { $0.event == "photo-long-press" })
        XCTAssertTrue(app.staticTexts["admission-state"].label.contains("count=1;waiting=1"))
    }

    func testEffectsPopupHoldDragAndReturnKeepsPreview() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--photo-preview-ui-test", "--preview-effects-gesture-test",
            "-AppleLanguages", "(en)", "-AppleLocale", "en_US", "-app_language", "en"]
        app.launch()
        defer { app.terminate() }
        XCTAssertTrue(app.buttons["open-preview-0"].waitForExistence(timeout: 10))
        app.buttons["open-preview-0"].tap()
        let effects = app.buttons["Edit photo effects"]
        XCTAssertTrue(effects.waitForExistence(timeout: 5))
        effects.tap()
        let intensity = app.buttons.matching(NSPredicate(format: "label == %@ AND identifier != %@",
            "Intensity", "photo-grain-intensity")).firstMatch
        XCTAssertTrue(intensity.waitForExistence(timeout: 5))
        XCTAssertEqual(intensity.value as? String, "80%")
        let initialY = intensity.frame.midY
        let start = intensity.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
        start.press(forDuration: 0.65, thenDragTo: start.withOffset(CGVector(dx: 0, dy: -90)))
        XCTAssertNotEqual(intensity.value as? String, "80%", "Holding then dragging must adjust, not scroll the editor")
        XCTAssertEqual(intensity.frame.midY, initialY, accuracy: 1)
        XCTAssertFalse(app.buttons["preview-test-queue"].isHittable)
        let shot = XCTAttachment(screenshot: app.screenshot()); shot.lifetime = .keepAlways
        shot.name = "Preview effects after held intensity drag"; add(shot)
        app.buttons["photo-effects-editor-back"].tap()
        XCTAssertTrue(app.staticTexts["preview-state"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["preview-test-queue"].isHittable)
        effects.tap()
        XCTAssertTrue(intensity.waitForExistence(timeout: 5))
        XCTAssertNotEqual(intensity.value as? String, "80%", "The released choice must persist on reopen")
        // The drag priority must not steal a stationary hold used by the
        // filter chooser, or enable the intensity wheel after turning it off.
        app.buttons["Photo filter"].press(forDuration: 0.65)
        let turnOff = app.buttons["Turn off filter"]
        XCTAssertTrue(turnOff.waitForExistence(timeout: 3))
        turnOff.tap()
        XCTAssertTrue(intensity.waitForExistence(timeout: 3))
        let disabledValue = intensity.value as? String
        let disabledStart = intensity.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
        disabledStart.press(forDuration: 0.65, thenDragTo: disabledStart.withOffset(CGVector(dx: 0, dy: -60)))
        XCTAssertEqual(intensity.value as? String, disabledValue)
    }

    func testRealBurstListAndPreviewAdmitOnlyCompleteLocalGroup() {
        continueAfterFailure = false
        for preview in [false, true] {
            for allLocal in [false, true] {
                let app = launchHoldFixture(["--burst-admission"] + (allLocal ? ["--all-local-admission"] : []))
                let group = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "enqueue-burst-")).firstMatch
                XCTAssertTrue(group.waitForExistence(timeout: 10))
                app.buttons["admission-connection"].tap()
                XCTAssertTrue(app.buttons["admission-connection"].waitForExistence(timeout: 5))
                if preview {
                    let cell = app.descendants(matching: .any).matching(identifier: "burst-image-701").firstMatch
                    cell.press(forDuration: 0.8)
                    XCTAssertTrue(app.buttons["Collapse"].waitForExistence(timeout: 5))
                    app.buttons["Collapse"].tap()
                    let transfer = app.buttons["Transfer this group"]
                    XCTAssertTrue(transfer.waitForExistence(timeout: 5))
                    transfer.tap()
                } else { group.tap() }
                if allLocal {
                    let completed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label CONTAINS %@", "count=3;waiting=0;done=3"), object: app.staticTexts["admission-state"])
                    XCTAssertEqual(XCTWaiter.wait(for: [completed], timeout: 10), .completed)
                } else {
                    XCTAssertTrue(app.staticTexts["photo-list-hint"].waitForExistence(timeout: 3))
                    XCTAssertTrue(app.staticTexts["admission-state"].label.contains("count=0"))
                    XCTAssertEqual(app.staticTexts["admission-flight-state"].label, "flights=0;held=0")
                    if preview { XCTAssertTrue(app.staticTexts["preview-state"].exists) }
                }
                app.terminate()
            }
        }
    }

    func testCollapsedBurstTapClosesAndExpandStaysIndependent() throws {
        continueAfterFailure = false
        let app = launchHoldFixture(["--burst-admission"])
        defer { app.terminate() }
        let cell = app.descendants(matching: .any).matching(identifier: "burst-image-701").firstMatch
        let preview = app.staticTexts["preview-state"]
        let collapse = app.buttons["Collapse"]
        let expand = app.buttons["Expand"]

        func expandWithSlide() throws {
            app.buttons["clear-trace"].tap()
            expand.tap()
            XCTAssertTrue(collapse.waitForExistence(timeout: 5))
            let trace = try readHoldTrace(app, name: "burst-expand-paging-frames")
            let intermediateOffsets = trace.compactMap { event -> Double? in
                guard event.event.hasPrefix("preview-page:"),
                      let offset = event.event.components(separatedBy: "offset=").last else { return nil }
                return Double(offset)
            }.filter { abs($0) > 0.02 }
            XCTAssertGreaterThan(intermediateOffsets.count, 3, "Expansion must slide across real intermediate offsets")
        }

        for location in [CGVector(dx: 0.5, dy: 0.5), CGVector(dx: 0.5, dy: 0.2)] {
            XCTAssertTrue(cell.waitForExistence(timeout: 5))
            cell.press(forDuration: 0.8)
            XCTAssertTrue(collapse.waitForExistence(timeout: 5))
            collapse.tap()
            XCTAssertTrue(expand.waitForExistence(timeout: 5))
            let transfer = app.buttons["Transfer this group"]
            XCTAssertEqual(transfer.frame.width, 48, accuracy: 1)
            XCTAssertEqual(expand.frame.width, transfer.frame.width, accuracy: 1)
            XCTAssertEqual(expand.frame.height, transfer.frame.height, accuracy: 1)
            XCTAssertEqual(transfer.frame.midY, expand.frame.midY, accuracy: 1)
            XCTAssertEqual(expand.frame.minX - transfer.frame.maxX, 22, accuracy: 1)
            let stack = app.descendants(matching: .any).matching(identifier: "preview-burst-stack").firstMatch
            XCTAssertTrue(stack.exists)
            XCTAssertEqual(stack.frame.midX, app.frame.midX, accuracy: 2)
            let shot = XCTAttachment(screenshot: app.screenshot())
            shot.name = "burst-collection-preview"; shot.lifetime = .keepAlways; add(shot)
            try expandWithSlide()
            let left = app.coordinate(withNormalizedOffset: CGVector(dx: 0.15, dy: 0.45))
            let right = app.coordinate(withNormalizedOffset: CGVector(dx: 0.85, dy: 0.45))
            left.press(forDuration: 0.05, thenDragTo: right)
            XCTAssertTrue(expand.waitForExistence(timeout: 5), "Swiping from the first member reaches the collection")
            XCTAssertTrue(stack.exists)
            try expandWithSlide()
            collapse.tap()
            XCTAssertTrue(expand.waitForExistence(timeout: 5))
            app.coordinate(withNormalizedOffset: location).tap()
            XCTAssertTrue(preview.waitForNonExistence(timeout: 5), "Tap at \(location) should exit the collection preview")
        }
    }

    func testClosingFirstBurstMemberPulsesOnlyItsPhotoCell() throws {
        continueAfterFailure = false
        let app = launchHoldFixture(["--burst-admission"])
        defer { app.terminate() }
        let collection = app.descendants(matching: .any).matching(identifier: "burst-image-701").firstMatch
        XCTAssertTrue(collection.waitForExistence(timeout: 5))
        collection.press(forDuration: 0.8)
        let preview = app.staticTexts["preview-state"]
        XCTAssertTrue(preview.waitForExistence(timeout: 5))
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.45)).tap()
        XCTAssertTrue(preview.waitForNonExistence(timeout: 5))
        XCTAssertTrue(collection.exists)
        XCTAssertTrue(app.descendants(matching: .any).matching(identifier: "photo-cell-701").firstMatch.exists)
        let trace = try readHoldTrace(app, name: "burst-member-return")
        XCTAssertEqual(trace.filter { $0.event.hasPrefix("preview-return-photo:") }.map(\.event),
            ["preview-return-photo:701"])
    }

    func testPagingDoesNotRebuildAlbumBehindPreview() throws {
        continueAfterFailure = false
        let app = launchHoldFixture(["--preview-admission", "--all-local-admission", "--preview-motion-fixture"])
        defer { app.terminate() }
        firstGridCenter(app).tap()
        let preview = app.staticTexts["preview-state"]
        XCTAssertTrue(preview.waitForExistence(timeout: 5))
        app.buttons["clear-trace"].tap()
        let right = app.coordinate(withNormalizedOffset: CGVector(dx: 0.85, dy: 0.45))
        let left = app.coordinate(withNormalizedOffset: CGVector(dx: 0.15, dy: 0.45))
        right.press(forDuration: 0.05, thenDragTo: left)
        XCTAssertTrue(preview.label.contains("page=1"))
        let trace = try readHoldTrace(app, name: "paging-with-album-behind-preview")
        XCTAssertTrue(trace.contains { $0.event.hasPrefix("preview-page:1:") })
        XCTAssertFalse(trace.contains { $0.event == "files-workspace-body" },
            "The album should not receive a selection update during paging")
    }

    func testHorizontalSwipeIntoBurstKeepsArtworkAndPagingResponsive() throws {
        continueAfterFailure = false
        let app = launchHoldFixture(["--preview-admission", "--burst-admission", "--single-before-burst"])
        defer { app.terminate() }
        let file = app.descendants(matching: .any).matching(identifier: "photo-cell-701").firstMatch
        XCTAssertTrue(file.waitForExistence(timeout: 5))
        file.tap()
        let preview = app.staticTexts["preview-state"]
        XCTAssertTrue(preview.waitForExistence(timeout: 5))
        let right = app.coordinate(withNormalizedOffset: CGVector(dx: 0.85, dy: 0.45))
        let left = app.coordinate(withNormalizedOffset: CGVector(dx: 0.15, dy: 0.45))
        app.buttons["clear-trace"].tap()
        right.press(forDuration: 0.05, thenDragTo: left, withVelocity: .slow, thenHoldForDuration: 0.1)
        XCTAssertTrue(app.buttons["Expand"].waitForExistence(timeout: 5))
        let trace = try readHoldTrace(app, name: "single-photo-to-burst")
        let pageOffsets = trace.filter { $0.event.hasPrefix("preview-page:") && !$0.event.hasSuffix("offset=0.0") }
        XCTAssertGreaterThan(pageOffsets.count, 5)
        let slideStart = try XCTUnwrap(pageOffsets.first?.milliseconds)
        let slideEnd = try XCTUnwrap(pageOffsets.last?.milliseconds)
        let artworkUpdates = trace.filter {
            $0.event.hasPrefix("preview-burst-artwork:") && (slideStart...slideEnd).contains($0.milliseconds)
        }
        XCTAssertLessThanOrEqual(artworkUpdates.count, 1, "Mounting the incoming page may happen before the first offset")
        XCTAssertFalse(trace.contains { $0.event == "files-workspace-body" })
        left.press(forDuration: 0.05, thenDragTo: right)
        XCTAssertTrue(app.buttons["preview-queue-action"].waitForExistence(timeout: 5))
        XCTAssertTrue(preview.label.contains("page=0"))
    }

    func testRealListRejectsMissingAndMixedSourcesThenAcceptsLocalOriginal() {
        let app = XCUIApplication()
        app.launchArguments = ["--list-admission-ui-test", "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        defer { app.terminate() }
        let missing = app.descendants(matching: .any).matching(identifier: "photo-cell-702").firstMatch
        XCTAssertTrue(missing.waitForExistence(timeout: 10))
        missing.tap()
        XCTAssertTrue(app.staticTexts["photo-list-hint"].waitForExistence(timeout: 3))
        XCTAssertTrue(app.staticTexts["admission-state"].label.contains("count=0"))
        XCTAssertEqual(app.staticTexts["admission-flight-state"].label, "flights=0;held=0")
        let group = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "enqueue-day-")).firstMatch
        XCTAssertTrue(group.exists)
        group.tap()
        XCTAssertTrue(app.staticTexts["admission-state"].label.contains("count=0"))
        XCTAssertEqual(app.staticTexts["admission-flight-state"].label, "flights=0;held=0")
        let local = app.descendants(matching: .any).matching(identifier: "photo-cell-701").firstMatch
        local.tap()
        let completed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label CONTAINS %@", "count=1;waiting=0;done=1"), object: app.staticTexts["admission-state"])
        XCTAssertEqual(XCTWaiter.wait(for: [completed], timeout: 10), .completed)
    }

    func testRealListReconnectAllowsDeferredMissingSource() {
        let app = XCUIApplication()
        app.launchArguments = ["--list-admission-ui-test", "--defer-admission"]
        app.launch()
        defer { app.terminate() }
        let missing = app.descendants(matching: .any).matching(identifier: "photo-cell-702").firstMatch
        XCTAssertTrue(missing.waitForExistence(timeout: 10))
        missing.tap()
        XCTAssertTrue(app.staticTexts["photo-list-hint"].waitForExistence(timeout: 3))
        XCTAssertTrue(app.staticTexts["admission-state"].label.contains("count=0"))
        XCTAssertEqual(app.staticTexts["admission-flight-state"].label, "flights=0;held=0")
        app.buttons["admission-connection"].tap()
        missing.tap()
        let waiting = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label CONTAINS %@", "count=1;waiting=1;done=0"), object: app.staticTexts["admission-state"])
        XCTAssertEqual(XCTWaiter.wait(for: [waiting], timeout: 10), .completed)
    }

    func testRealListPreviewRejectsWithoutQueueOrFlightAndKeepsPreview() {
        // A retired offline catalog intentionally does not scan. Load the real
        // catalog first, then disconnect while its preview remains mounted.
        let app = launchHoldFixture(["--preview-admission"])
        defer { app.terminate() }
        let missing = app.descendants(matching: .any).matching(identifier: "photo-cell-702").firstMatch
        XCTAssertTrue(missing.waitForExistence(timeout: 10))
        missing.tap()
        XCTAssertTrue(app.staticTexts["preview-state"].waitForExistence(timeout: 5))
        app.buttons["admission-connection"].tap()
        let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.65))
        let end = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.25))
        start.press(forDuration: 0.05, thenDragTo: end)
        XCTAssertTrue(app.staticTexts["photo-list-hint"].waitForExistence(timeout: 3))
        XCTAssertTrue(app.staticTexts["admission-state"].label.contains("count=0"))
        XCTAssertEqual(app.staticTexts["admission-flight-state"].label, "flights=0;held=0")
        XCTAssertTrue(app.staticTexts["preview-state"].exists)
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.lifetime = .keepAlways
        add(shot)
    }

    func testPreviewUpwardDragAcceptsOnceAndKeepsPagerUsable() throws {
        continueAfterFailure = false
        // The straight-line trajectory below assumes an unrotated opening.
        // Other UI tests exercise rotation and write its persisted preference.
        let app = launchHoldFixture(["--preview-admission", "--defer-admission", "--all-local-admission", "--preview-motion-fixture",
                                     "-preview_rotation_quarter_turns", "0", "-album_preview_match_orientation", "NO"])
        defer { app.terminate() }
        firstGridCenter(app).tap()
        XCTAssertTrue(app.staticTexts["preview-state"].waitForExistence(timeout: 5))
        let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.62))
        let end = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.3))
        start.press(forDuration: 0.05, thenDragTo: start.withOffset(CGVector(dx: 0, dy: -45)))
        XCTAssertTrue(app.staticTexts["admission-state"].label.contains("count=0"))
        start.press(forDuration: 0.05, thenDragTo: start.withOffset(CGVector(dx: 0, dy: 100)))
        XCTAssertTrue(app.staticTexts["admission-state"].label.contains("count=0"))
        start.press(forDuration: 0.05, thenDragTo: end)
        let trace = try readHoldTrace(app, name: "preview-opening-and-upward")
        let pages = trace.filter { $0.event.hasPrefix("preview-page:") }
        XCTAssertFalse(pages.isEmpty)
        XCTAssertTrue(pages.allSatisfy { $0.event == "preview-page:0:offset=0.0" },
            "Opening and vertical scaling must never be interpreted as horizontal paging: \(pages.map(\.event))")
        let viewports = Set(trace.filter { $0.event.hasPrefix("preview-viewport:") }.map(\.event))
        XCTAssertEqual(viewports.count, 1, "Safe-area sizing must remain fixed through opening, FHD and throw: \(viewports)")
        let fhdTime = try XCTUnwrap(trace.first { $0.event.hasPrefix("preview-image:fhd:") }?.milliseconds)
        let openingStart = try XCTUnwrap(trace.first { $0.event == "preview-opening-first-animation-frame" }?.milliseconds)
        let imageFrames = trace.filter {
            $0.milliseconds > openingStart && $0.milliseconds < fhdTime && $0.event.hasPrefix("preview-image:thumb:")
        }
        XCTAssertGreaterThan(imageFrames.count, 3)
        let rects = imageFrames.map { $0.event.split(separator: ":").dropFirst(3).compactMap { Double($0) } }
        let first = try XCTUnwrap(rects.first), last = try XCTUnwrap(rects.last)
        XCTAssertGreaterThan(last[2] - first[2], 40)
        for rect in rects {
            let fraction = (rect[2] - first[2]) / (last[2] - first[2])
            XCTAssertEqual(rect[1], first[1] + (last[1] - first[1]) * fraction, accuracy: 2,
                "Opening must stay on one continuous trajectory regardless of sample timing")
        }
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = "preview-after-upward-flight"; shot.lifetime = .keepAlways; add(shot)
        let accepted = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label CONTAINS %@", "count=1;waiting=1"), object: app.staticTexts["admission-state"])
        XCTAssertEqual(XCTWaiter.wait(for: [accepted], timeout: 5), .completed)
        XCTAssertTrue(app.staticTexts["preview-state"].exists)
        XCTAssertEqual(app.staticTexts["admission-flight-state"].label, "flights=0;held=0")
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.85, dy: 0.45))
            .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.15, dy: 0.45)))
        XCTAssertTrue(app.staticTexts["preview-state"].label.contains("page=1"))
        start.press(forDuration: 0.05, thenDragTo: end)
        let second = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label CONTAINS %@", "count=2;waiting=2"), object: app.staticTexts["admission-state"])
        XCTAssertEqual(XCTWaiter.wait(for: [second], timeout: 5), .completed)
    }

    func testUpwardDiagonalLocksPagerAndDoesNotRebuildPreviewPerMove() throws {
        continueAfterFailure = false
        let app = launchHoldFixture(["--preview-admission", "--defer-admission", "--all-local-admission", "--preview-motion-fixture"])
        defer { app.terminate() }
        firstGridCenter(app).tap()
        XCTAssertTrue(app.staticTexts["preview-state"].waitForExistence(timeout: 5))
        app.buttons["clear-trace"].tap()
        let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.7, dy: 0.65))
        start.press(forDuration: 0.05, thenDragTo: start.withOffset(CGVector(dx: -130, dy: -220)),
                    withVelocity: XCUIGestureVelocity(rawValue: 200), thenHoldForDuration: 0.15)
        let trace = try readHoldTrace(app, name: "upward-diagonal-paging-and-rendering")
        let moves = trace.filter { $0.event.hasPrefix("queue-move:") }
        XCTAssertGreaterThan(moves.count, 5)
        let begin = try XCTUnwrap(moves.dropFirst(3).first?.milliseconds)
        let end = try XCTUnwrap(moves.last?.milliseconds)
        let rebuilds = trace.filter { $0.event == "preview-body" && $0.milliseconds > begin && $0.milliseconds < end }
        XCTAssertLessThanOrEqual(rebuilds.count, 1, "Finger tracking must not rebuild the whole preview: \(rebuilds.count) bodies / \(moves.count) moves")
        let images = trace.filter { $0.event.hasPrefix("preview-image:fhd:") && $0.milliseconds > begin && $0.milliseconds < end }
        let frames = images.map { $0.event.split(separator: ":").dropFirst(3).compactMap { Double($0) } }
        XCTAssertGreaterThan(frames.count, 5)
        for frame in frames {
            XCTAssertEqual(frame[0] + frame[2] / 2, app.frame.width / 2, accuracy: 1,
                "Horizontal finger movement must not move the displayed photo sideways")
        }
        for (previous, next) in zip(frames, frames.dropFirst()) {
            XCTAssertLessThanOrEqual(next[1], previous[1] + 0.1, "The upward image trajectory must not jump back")
            XCTAssertLessThan(previous[1] - next[1], 20, "Slow tracking must not jump between distant positions")
        }
        XCTAssertTrue(app.staticTexts["preview-state"].label.contains("page=0"))
        XCTAssertTrue(app.staticTexts["admission-state"].label.contains("count=1;waiting=1"))
        let pages = trace.filter { $0.event.hasPrefix("preview-page:") }
        XCTAssertTrue(pages.allSatisfy { $0.event == "preview-page:0:offset=0.0" }, "Upward drag must not move the horizontal pager: \(pages.map(\.event))")
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.85, dy: 0.45))
            .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.15, dy: 0.45)))
        XCTAssertTrue(app.staticTexts["preview-state"].label.contains("page=1"), "Lift-off must release the pager for the next gesture")
    }

    func testOfflineRejectionHintIsAbovePreviewAndPreviewStaysOpen() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--photo-preview-ui-test", "--preview-offline-admission", "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        defer { app.terminate() }
        XCTAssertTrue(app.buttons["open-preview-0"].waitForExistence(timeout: 10))
        app.buttons["open-preview-0"].tap()
        XCTAssertTrue(app.staticTexts["preview-state"].waitForExistence(timeout: 10))
        let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.65))
        let end = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.25))
        start.press(forDuration: 0.05, thenDragTo: end)
        let hint = app.staticTexts["photo-list-hint"]
        XCTAssertTrue(hint.waitForExistence(timeout: 3))
        XCTAssertTrue(app.staticTexts["preview-state"].exists)
        let screenshot = XCTAttachment(screenshot: app.screenshot())
        screenshot.lifetime = .keepAlways
        add(screenshot)
        let removed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: hint)
        XCTAssertEqual(XCTWaiter.wait(for: [removed], timeout: 5), .completed)
        XCTAssertTrue(app.staticTexts["preview-state"].exists)
    }

    func testAlbumAutoOrientationPersistsAndManualRotationTurnsItOff() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--photo-preview-ui-test", "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        defer { app.terminate() }
        let open = app.buttons["open-preview-0"]
        let automatic = app.buttons["preview-auto-orientation"]
        let manual = app.buttons["preview-manual-rotation"]
        XCTAssertTrue(open.waitForExistence(timeout: 10))
        open.tap()
        XCTAssertTrue(automatic.waitForExistence(timeout: 5))
        if automatic.value as? String != "1" { automatic.tap() }
        XCTAssertEqual(automatic.value as? String, "1")
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.45)).tap()
        let closed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: automatic)
        XCTAssertEqual(XCTWaiter.wait(for: [closed], timeout: 5), .completed)
        open.tap()
        XCTAssertTrue(automatic.waitForExistence(timeout: 5))
        XCTAssertEqual(automatic.value as? String, "1")
        XCTAssertTrue(manual.isHittable)
        manual.tap()
        XCTAssertEqual(automatic.value as? String, "0")
    }

    func testPreviewToolsLineUpWithQueueAndManualRotation() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--photo-preview-ui-test", "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        defer { app.terminate() }
        let open = app.buttons["open-preview-0"]
        XCTAssertTrue(open.waitForExistence(timeout: 10))
        open.tap()
        let queue = app.buttons["preview-queue-action"]
        let automatic = app.buttons["preview-auto-orientation"]
        let rotation = app.buttons["preview-manual-rotation"]
        XCTAssertTrue(queue.waitForExistence(timeout: 5))
        XCTAssertTrue(automatic.isHittable)
        XCTAssertTrue(rotation.isHittable)
        let screenshot = XCTAttachment(screenshot: app.screenshot())
        screenshot.name = "preview-queue-tool-alignment"
        screenshot.lifetime = .keepAlways
        add(screenshot)
        XCTAssertEqual(automatic.frame.midY, queue.frame.midY, accuracy: 1)
        XCTAssertEqual(queue.frame.minX - automatic.frame.maxX, 12, accuracy: 1)
        XCTAssertEqual(rotation.frame.midX, queue.frame.midX, accuracy: 1)
        XCTAssertEqual(queue.frame.minY - rotation.frame.maxY, 12, accuracy: 1)
    }

    func testSingleTapClosesFromPhotoAndEmptyViewport() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--photo-preview-ui-test", "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        defer { app.terminate() }
        let open = app.buttons["open-preview-0"]
        let state = app.staticTexts["preview-state"]
        XCTAssertTrue(open.waitForExistence(timeout: 10))

        for (location, rotate) in [(CGVector(dx: 0.5, dy: 0.45), false), (CGVector(dx: 0.5, dy: 0.22), false),
                                   (CGVector(dx: 0.5, dy: 0.45), true), (CGVector(dx: 0.17, dy: 0.08), false)] {
            open.tap()
            XCTAssertTrue(state.waitForExistence(timeout: 5))
            if rotate {
                let rotateButton = app.buttons["Rotate photo"]
                XCTAssertTrue(rotateButton.waitForExistence(timeout: 5))
                rotateButton.tap()
            }
            app.coordinate(withNormalizedOffset: location).tap()
            let closed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: state)
            XCTAssertEqual(XCTWaiter.wait(for: [closed], timeout: 4), .completed, "Tap at \(location) should exit preview")
        }
    }

    func testPagingPinchRestoreCloseAndNewOpeningIndex() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--photo-preview-ui-test"]
        app.launch()
        defer { app.terminate() }
        XCTAssertTrue(app.buttons["open-preview-0"].waitForExistence(timeout: 10))
        app.buttons["open-preview-0"].tap()
        let state = app.staticTexts["preview-state"]
        func expect(_ text: String) {
            let expectation = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label CONTAINS %@", text), object: state)
            XCTAssertEqual(XCTWaiter.wait(for: [expectation], timeout: 10), .completed)
        }
        expect("page=0")
        let center = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.45))
        let right = app.coordinate(withNormalizedOffset: CGVector(dx: 0.85, dy: 0.45))
        let left = app.coordinate(withNormalizedOffset: CGVector(dx: 0.15, dy: 0.45))
        right.press(forDuration: 0.05, thenDragTo: left)
        expect("page=1")
        app.pinch(withScale: 2, velocity: 1)
        expect("zoom=1")
        expect("pinch=0")
        center.tap()
        let stillOpen = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: state)
        stillOpen.isInverted = true
        XCTAssertEqual(XCTWaiter.wait(for: [stillOpen], timeout: 0.75), .completed)
        right.press(forDuration: 0.05, thenDragTo: left)
        expect("page=1")
        center.doubleTap()
        expect("zoom=0")
        center.tap()
        XCTAssertTrue(state.waitForNonExistence(timeout: 5), "A tap on the restored photo must dismiss the preview")
        XCTAssertTrue(app.buttons["open-preview-2"].waitForExistence(timeout: 10))
        app.buttons["open-preview-2"].tap()
        expect("page=2")
        expect("zoom=0")
        center.tap()
        XCTAssertTrue(state.waitForNonExistence(timeout: 5))
    }
}
