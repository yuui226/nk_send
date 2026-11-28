import XCTest

@MainActor
final class RemoteToolsInteractionUITests: XCTestCase {
    func testPresetFirstFolderConfirmationCancellationLeavesEditorInteractive() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--remote-tools-ui-test", "--remote-preset-ui-test", "--remote-preset-empty-folder-ui-test",
                               "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch(); defer { app.terminate() }
        app.buttons["test-preset-open"].tap()
        let empty = app.buttons["C9 · Empty"]
        XCTAssertTrue(empty.waitForExistence(timeout: 10)); empty.tap()
        let folder = app.buttons["remote-preset-folder"]
        XCTAssertTrue(folder.waitForExistence(timeout: 5)); folder.tap()
        let confirm = app.buttons["OK"]
        XCTAssertTrue(confirm.waitForExistence(timeout: 5)); confirm.tap()
        let cancel = app.buttons["Cancel"]
        XCTAssertTrue(cancel.waitForExistence(timeout: 20)); cancel.tap()
        XCTAssertTrue(folder.waitForExistence(timeout: 5))
        let enabled = XCTNSPredicateExpectation(predicate: NSPredicate(format: "enabled == true"), object: folder)
        XCTAssertEqual(XCTWaiter.wait(for: [enabled], timeout: 5), .completed)
        let back = app.buttons["remote-preset-back"]
        XCTAssertTrue(back.isEnabled); back.tap()
        XCTAssertTrue(empty.waitForExistence(timeout: 5)); XCTAssertTrue(empty.isEnabled)
        XCTAssertEqual(app.staticTexts["test-preset-events"].label, "ready")
    }

    func testPresetUserFileCanWriteEmptyC9ActivateClearAndReturnFromPicker() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--remote-tools-ui-test", "--remote-preset-ui-test",
                               "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        // Synthetic, neutral NP3 without a curve. The production file reader
        // still validates its container, fields and camera dataset conversion.
        func integer(_ value: UInt32) -> Data {
            Data([UInt8(truncatingIfNeeded: value >> 24), UInt8(truncatingIfNeeded: value >> 16),
                  UInt8(truncatingIfNeeded: value >> 8), UInt8(truncatingIfNeeded: value)])
        }
        var bytes = Data([78, 67, 80, 0])
        var name = Data("Test Neutral".utf8); name.append(Data(repeating: 0, count: 20 - name.count))
        var fields: [(UInt32, Data)] = [(0x100, Data("0300".utf8)), (0x200, name),
            (0x300, Data([0, 0xC3])), (0x400, Data([0, 0])), (0x500, Data([255, 1]))]
        for tag in stride(from: UInt32(0x600), through: 0xB00, by: 0x100) { fields.append((tag, Data([128, 4]))) }
        fields += [(0xC00, Data([255, 0])), (0xD00, Data([255, 0])), (0xE00, Data([255, 4]))]
        for tag in stride(from: UInt32(0xF00), through: 0x1300, by: 0x100) { fields.append((tag, Data([255, 1]))) }
        fields += [(0x1400, Data([128, 1])), (0x1500, Data([255, 10])), (0x1600, Data([128, 4]))]
        for (tag, value) in fields { bytes += integer(tag) + integer(UInt32(value.count)) + value }
        bytes += Data(repeating: 0, count: 4)
        app.launchEnvironment["ZTRANSFER_TEST_NP3"] = bytes.base64EncodedString()
        app.launch(); defer { app.terminate() }
        app.buttons["test-preset-open"].tap()
        let edit = app.buttons["remote-preset-edit-209"]
        XCTAssertTrue(edit.waitForExistence(timeout: 10)); XCTAssertTrue(edit.isEnabled)
        // Enter via the empty row, not by setting editingSlot in test code.
        app.buttons["C9 · Empty"].tap()
        let preset = app.buttons["User Neutral"]
        XCTAssertTrue(preset.waitForExistence(timeout: 5))
        let enabled = XCTNSPredicateExpectation(predicate: NSPredicate(format: "enabled == true"), object: preset)
        XCTAssertEqual(XCTWaiter.wait(for: [enabled], timeout: 5), .completed)
        preset.tap()
        let events = app.staticTexts["test-preset-events"]
        func waitForEvent(_ value: String) {
            let expected = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label CONTAINS %@", value), object: events)
            XCTAssertEqual(XCTWaiter.wait(for: [expected], timeout: 5), .completed, events.label)
        }
        waitForEvent("write=209:Test Neutral")
        let written = app.buttons["C9 · Test Neutral"]
        XCTAssertTrue(written.waitForExistence(timeout: 5)); written.tap()
        waitForEvent("activate=209")
        edit.tap()
        let folder = app.buttons["remote-preset-folder"]
        XCTAssertTrue(folder.waitForExistence(timeout: 5)); folder.tap()
        let cancel = app.buttons["Cancel"]
        XCTAssertTrue(cancel.waitForExistence(timeout: 20)); cancel.tap()
        XCTAssertTrue(preset.waitForExistence(timeout: 5)); XCTAssertTrue(preset.isEnabled)
        let clear = app.buttons["remote-preset-clear"]
        XCTAssertTrue(clear.waitForExistence(timeout: 5)); clear.tap()
        let confirm = app.buttons["OK"]
        XCTAssertTrue(confirm.waitForExistence(timeout: 5)); confirm.tap()
        waitForEvent("clear=209")
        XCTAssertTrue(app.buttons["C9 · Empty"].waitForExistence(timeout: 5))
        XCTAssertFalse(events.label.contains("notice="), events.label)
        let image = XCTAttachment(screenshot: app.screenshot())
        image.name = "preset-C9-write-activate-picker-clear"; image.lifetime = .keepAlways; add(image)
    }

    func testRotationCyclesBothLandscapesAndLockRetainsLayout() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--remote-tools-ui-test", "--remote-camera-tools-ui-test"]
        app.launch(); defer { app.terminate() }
        app.buttons["open-monitor"].tap()
        let input = app.otherElements["remote-viewfinder-input"]
        let rotate = app.buttons["remote-tool-rotate"]
        XCTAssertTrue(rotate.waitForExistence(timeout: 10))
        XCTAssertTrue(input.waitForExistence(timeout: 5))
        let portrait = input.frame
        let plate = XCTAttachment(screenshot: app.screenshot())
        plate.name = "Monitor fixed orientation controls"; plate.lifetime = .keepAlways; add(plate)
        for index in 0..<3 {
            rotate.tap()
            if index < 2 {
                XCTAssertTrue(app.buttons["remote-landscape-dock"].waitForExistence(timeout: 5))
            } else {
                XCTAssertTrue(app.buttons["remote-tools-manage"].waitForExistence(timeout: 5))
            }
            XCTAssertTrue(input.isHittable)
            let shot = XCTAttachment(screenshot: app.screenshot())
            shot.name = "Monitor rotation \(index + 1)"; shot.lifetime = .keepAlways; add(shot)
        }
        XCTAssertEqual(input.frame.minX, portrait.minX, accuracy: 1)
        XCTAssertEqual(input.frame.minY, portrait.minY, accuracy: 1)
        XCTAssertEqual(input.frame.width, portrait.width, accuracy: 1)
        let lock = app.buttons["remote-tool-lock"]
        lock.tap()
        XCTAssertFalse(rotate.isEnabled)
        lock.tap()
        XCTAssertTrue(rotate.isEnabled)
    }

    func testLUTAnchorsToToolAndReturnsFromFolderPickerWithoutSystemSheet() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--remote-tools-ui-test", "--remote-camera-tools-ui-test",
                               "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        defer { app.terminate() }
        app.buttons["open-monitor"].tap()
        let tool = app.buttons["remote-tool-lut"]
        XCTAssertTrue(tool.waitForExistence(timeout: 10))
        tool.tap()
        let off = app.buttons["remote-lut-off"]
        XCTAssertTrue(off.waitForExistence(timeout: 5))
        XCTAssertLessThan(off.frame.minY - tool.frame.maxY, 22)
        XCTAssertGreaterThan(off.frame.minY, tool.frame.maxY)
        let portrait = XCTAttachment(screenshot: app.screenshot())
        portrait.name = "LUT anchored empty menu"; portrait.lifetime = .keepAlways; add(portrait)
        app.buttons["remote-lut-folder"].tap()
        let cancel = app.buttons["Cancel"]
        // DocumentManagerUICore runs in a separate system process. Its cold
        // simulator startup took 7.7s in the recorded control run, before the
        // remote controller even existed; this is not the popup animation.
        XCTAssertTrue(cancel.waitForExistence(timeout: 20))
        cancel.tap()
        XCTAssertTrue(off.waitForExistence(timeout: 5))
        XCTAssertTrue(off.isHittable, "Folder cancellation returns to the same menu")
        off.tap()
        let closed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: off)
        XCTAssertEqual(XCTWaiter.wait(for: [closed], timeout: 5), .completed)
        app.buttons["remote-tool-rotate"].tap()
        let dock = app.buttons["remote-landscape-dock"]
        XCTAssertTrue(dock.waitForExistence(timeout: 5))
        dock.tap()
        let toolbarGone = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: app.buttons["remote-tool-disp"])
        XCTAssertEqual(XCTWaiter.wait(for: [toolbarGone], timeout: 5), .completed)
        XCTAssertTrue(tool.waitForExistence(timeout: 5))
        if !app.frame.contains(tool.frame) {
            // The monitor rotates its canvas, not the OS interface. Local
            // vertical scrolling becomes a rightward drag in this +90° host.
            let scroll = app.scrollViews.containing(.button, identifier: "remote-tool-lut").firstMatch
            scroll.coordinate(withNormalizedOffset: CGVector(dx: 0.2, dy: 0.5))
                .press(forDuration: 0.05, thenDragTo: scroll.coordinate(withNormalizedOffset: CGVector(dx: 0.85, dy: 0.5)))
        }
        XCTAssertTrue(app.frame.contains(tool.frame))
        XCTAssertTrue(tool.isHittable)
        tool.tap()
        XCTAssertTrue(off.waitForExistence(timeout: 5))
        XCTAssertTrue(app.frame.insetBy(dx: -1, dy: -1).contains(off.frame))
        let landscape = XCTAttachment(screenshot: app.screenshot())
        landscape.name = "LUT anchored rotated menu"; landscape.lifetime = .keepAlways; add(landscape)
        off.tap()
        let rotatedClosed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: off)
        XCTAssertEqual(XCTWaiter.wait(for: [rotatedClosed], timeout: 5), .completed)
    }

    func testLUTCategoryScrollSelectionMetalCommitAndOffUseProductionPanel() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--remote-tools-ui-test", "--remote-lut-list-ui-test",
                               "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        defer { app.terminate() }
        app.buttons["test-lut-open"].tap()
        let first = app.buttons["remote-lut-option-A-00"]
        XCTAssertTrue(first.waitForExistence(timeout: 5))
        let off = app.buttons["remote-lut-off"], header = off.frame
        XCTAssertEqual(app.tables.count, 2)
        let files = app.tables.element(boundBy: 1)
        files.swipeUp()
        XCTAssertFalse(first.isHittable)
        XCTAssertEqual(off.frame, header, "Global actions must not scroll with files")
        let category = app.buttons["remote-lut-category-folder:B"]
        XCTAssertTrue(category.isHittable, "Scrolling files leaves categories untouched")
        category.tap()
        XCTAssertTrue(app.buttons["remote-lut-option-B-00"].isHittable)
        let selected = app.buttons["remote-lut-option-B-03"]
        let screenshot = XCTAttachment(screenshot: app.screenshot())
        screenshot.name = "LUT independent category and file columns"; screenshot.lifetime = .keepAlways; add(screenshot)
        selected.tap()
        let active = app.staticTexts["test-lut-active"]
        let committed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label == %@", "B-03"), object: active)
        XCTAssertEqual(XCTWaiter.wait(for: [committed], timeout: 5), .completed)
        let closed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: off)
        XCTAssertEqual(XCTWaiter.wait(for: [closed], timeout: 5), .completed)
        app.buttons["test-lut-open"].tap()
        XCTAssertTrue(selected.waitForExistence(timeout: 5))
        XCTAssertTrue(selected.isSelected)
        XCTAssertTrue(category.isSelected)
        off.tap()
        let cleared = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label == %@", "off"), object: active)
        XCTAssertEqual(XCTWaiter.wait(for: [cleared], timeout: 5), .completed)
    }

    func testMonitorHintUsesHeaderAndRotatedViewfinderAnchorsWithoutTouchThrough() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--remote-tools-ui-test", "--remote-camera-tools-ui-test", "--remote-hint-ui-test",
                               "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        defer { app.terminate() }
        app.buttons["open-monitor"].tap()
        let input = app.otherElements["remote-viewfinder-input"]
        XCTAssertTrue(input.waitForExistence(timeout: 10))
        input.tap()
        let hint = app.staticTexts["remote-monitor-hint"]
        XCTAssertTrue(hint.waitForExistence(timeout: 4))
        XCTAssertEqual(hint.label, "Switch the camera to autofocus to use tap focus")
        XCTAssertLessThan(hint.frame.maxY, input.frame.minY)
        XCTAssertLessThan(hint.frame.maxX, app.buttons["remote-monitor-back"].frame.minX)
        XCTAssertLessThanOrEqual(hint.frame.width, 264)
        XCTAssertEqual(hint.frame.height, 26, accuracy: 1)
        let portrait = XCTAttachment(screenshot: app.screenshot())
        portrait.name = "Monitor hint portrait header"; portrait.lifetime = .keepAlways; add(portrait)
        app.buttons["remote-tool-rotate"].tap()
        XCTAssertTrue(app.buttons["remote-landscape-dock"].waitForExistence(timeout: 8))
        input.tap()
        XCTAssertTrue(hint.waitForExistence(timeout: 4))
        // A +90° local canvas maps its 20%-height anchor to the right side
        // of the still-portrait host. The 40pt slot is centered at +20pt.
        let image = input.frame, bubble = hint.frame
        XCTAssertEqual(bubble.midY, image.midY, accuracy: 2)
        XCTAssertEqual(bubble.midX, image.maxX - image.width * 0.20 - 20, accuracy: 2)
        XCTAssertLessThanOrEqual(bubble.height, 256)
        let before = input.value as? String
        hint.tap()
        XCTAssertEqual(input.value as? String, before, "Surface blocks taps from reaching the viewfinder")
        input.tap()
        XCTAssertNotEqual(input.value as? String, before, "The rest of the image remains interactive")
        let landscape = XCTAttachment(screenshot: app.screenshot())
        landscape.name = "Monitor hint landscape image anchor"; landscape.lifetime = .keepAlways; add(landscape)
    }

    func testShutterQuickTapHoldCancelAndLandscapeReleaseUseProductionInput() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--remote-tools-ui-test", "--remote-camera-tools-ui-test", "--remote-shutter-ui-test"]
        app.launch()
        defer { app.terminate() }
        app.buttons["open-monitor"].tap()
        let shutter = app.buttons["remote-shutter"]
        XCTAssertTrue(shutter.waitForExistence(timeout: 10))
        let events = app.staticTexts["test-shutter-events"]
        func expect(_ label: String) {
            let expected = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label == %@", label), object: events)
            XCTAssertEqual(XCTWaiter.wait(for: [expected], timeout: 8), .completed, events.label)
        }
        shutter.tap()
        expect("focus=0 finished=0 capture=1")
        let enabled = XCTNSPredicateExpectation(predicate: NSPredicate(format: "enabled == true"), object: shutter)
        XCTAssertEqual(XCTWaiter.wait(for: [enabled], timeout: 8), .completed)
        let center = shutter.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
        center.press(forDuration: 0.4, thenDragTo: center.withOffset(CGVector(dx: 100, dy: 0)),
                     withVelocity: .fast, thenHoldForDuration: 0)
        expect("focus=1 finished=1 capture=1")
        shutter.press(forDuration: 0.4)
        expect("focus=2 finished=2 capture=2")
        app.buttons["remote-tool-rotate"].tap()
        XCTAssertTrue(app.buttons["remote-landscape-dock"].waitForExistence(timeout: 8))
        shutter.press(forDuration: 0.4)
        expect("focus=3 finished=3 capture=3")
    }

    func testParameterLongListStartsThreeRowsBeforeCurrentValue() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--remote-tools-ui-test", "--remote-camera-tools-ui-test", "--remote-exposure-ui-test", "--remote-exposure-long-list-ui-test"]
        app.launch()
        defer { app.terminate() }
        app.buttons["open-monitor"].tap()
        let iso = app.buttons["remote-parameter-iso"]
        XCTAssertTrue(iso.waitForExistence(timeout: 10))
        iso.tap()
        let selected = app.buttons["remote-parameter-choice-2000"]
        XCTAssertTrue(selected.waitForExistence(timeout: 8))
        XCTAssertTrue(selected.isHittable)
        let first = app.buttons["remote-parameter-choice-1700"]
        XCTAssertTrue(first.isHittable)
        XCTAssertFalse(app.buttons["remote-parameter-choice-100"].isHittable)
        let image = XCTAttachment(screenshot: app.screenshot())
        image.name = "Parameter list initial offset"
        image.lifetime = .keepAlways
        add(image)
        first.tap()
        let closed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: first)
        XCTAssertEqual(XCTWaiter.wait(for: [closed], timeout: 8), .completed)
        let value = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == %@", "1700"), object: iso)
        XCTAssertEqual(XCTWaiter.wait(for: [value], timeout: 8), .completed)
    }

    func testParameterValueListAnchorsSelectsAndClosesInBothOrientations() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--remote-tools-ui-test", "--remote-camera-tools-ui-test", "--remote-exposure-ui-test"]
        app.launch()
        defer { app.terminate() }
        app.buttons["open-monitor"].tap()
        let iso = app.buttons["remote-parameter-iso"]
        XCTAssertTrue(iso.waitForExistence(timeout: 10))
        iso.tap()
        let option = app.buttons["remote-parameter-choice-200"]
        XCTAssertTrue(option.waitForExistence(timeout: 8))
        XCTAssertEqual(option.label, "200")
        XCTAssertGreaterThanOrEqual(option.frame.minY, iso.frame.maxY)
        let portrait = XCTAttachment(screenshot: app.screenshot())
        portrait.name = "Portrait parameter anchored list"
        portrait.lifetime = .keepAlways
        add(portrait)
        option.tap()
        let closed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: option)
        XCTAssertEqual(XCTWaiter.wait(for: [closed], timeout: 8), .completed)
        let value = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == %@", "200"), object: iso)
        XCTAssertEqual(XCTWaiter.wait(for: [value], timeout: 8), .completed)
        app.buttons["remote-tool-rotate"].tap()
        XCTAssertTrue(app.buttons["remote-landscape-dock"].waitForExistence(timeout: 8))
        iso.tap()
        let next = app.buttons["remote-parameter-choice-800"]
        XCTAssertTrue(next.waitForExistence(timeout: 8))
        XCTAssertFalse(next.frame.intersects(iso.frame))
        let landscape = XCTAttachment(screenshot: app.screenshot())
        landscape.name = "Landscape parameter list beside tile"
        landscape.lifetime = .keepAlways
        add(landscape)
        next.tap()
        let dismissed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: next)
        XCTAssertEqual(XCTWaiter.wait(for: [dismissed], timeout: 8), .completed)
    }

    func testParameterAutoCornerDragAndLandscapeRemainIndependent() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--remote-tools-ui-test", "--remote-camera-tools-ui-test", "--remote-exposure-ui-test"]
        app.launch()
        defer { app.terminate() }
        app.buttons["open-monitor"].tap()
        let iso = app.descendants(matching: .any).matching(identifier: "remote-parameter-iso").firstMatch
        let auto = app.buttons["remote-parameter-iso-auto"]
        XCTAssertTrue(auto.waitForExistence(timeout: 10))
        func expect(_ element: XCUIElement, _ value: String) {
            let expectation = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == %@", value), object: element)
            XCTAssertEqual(XCTWaiter.wait(for: [expectation], timeout: 8), .completed)
        }
        expect(iso, "400"); expect(auto, "0")
        // Begin inside the AUTO hit region; exceeding vertical slop must use
        // the camera wheel and must not trigger the corner toggle on release.
        let start = auto.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.35))
        start.press(forDuration: 0.1, thenDragTo: start.withOffset(CGVector(dx: 0, dy: 26)), withVelocity: .slow, thenHoldForDuration: 0.1)
        expect(iso, "800"); expect(auto, "0")
        auto.tap()
        expect(auto, "1"); expect(iso, "640")
        let readOnly = XCTAttachment(screenshot: app.screenshot())
        readOnly.name = "Parameter tiles with AUTO and read-only shutter"
        readOnly.lifetime = .keepAlways
        add(readOnly)
        auto.tap()
        expect(auto, "0"); expect(iso, "800")
        app.buttons["remote-tool-rotate"].tap()
        XCTAssertTrue(app.buttons["remote-landscape-dock"].waitForExistence(timeout: 8))
        XCTAssertTrue(auto.isHittable)
        auto.tap()
        expect(auto, "1"); expect(iso, "640")
        let landscape = XCTAttachment(screenshot: app.screenshot())
        landscape.name = "Landscape parameter tiles"
        landscape.lifetime = .keepAlways
        add(landscape)
    }

    func testLandscapeShellAndDockWorkBeforeCameraHasLoaded() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--remote-tools-ui-test"]
        app.launch()
        defer { app.terminate() }
        app.buttons["open-monitor"].tap()
        let rotate = app.buttons["remote-tool-rotate"]
        XCTAssertTrue(rotate.waitForExistence(timeout: 10))
        rotate.tap()
        let dock = app.buttons["remote-landscape-dock"]
        XCTAssertTrue(dock.waitForExistence(timeout: 8))
        let disp = app.buttons["remote-tool-disp"]
        XCTAssertTrue(disp.waitForExistence(timeout: 8))
        XCTAssertFalse(app.buttons["remote-tools-manage"].exists)
        let trial = app.staticTexts["remote-trial-countdown"]
        XCTAssertTrue(trial.waitForExistence(timeout: 5))
        XCTAssertFalse(trial.frame.intersects(app.buttons["remote-monitor-back"].frame))
        XCTAssertEqual(trial.label, "5:00")
        let shell = XCTAttachment(screenshot: app.screenshot())
        shell.name = "Landscape shell before first frame"
        shell.lifetime = .keepAlways
        add(shell)
        dock.tap()
        let hd = app.buttons["remote-tool-hd"]
        XCTAssertTrue(hd.waitForExistence(timeout: 8))
        let outgoing = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: disp)
        XCTAssertEqual(XCTWaiter.wait(for: [outgoing], timeout: 8), .completed)
        XCTAssertTrue(hd.isHittable)
        let drawer = XCTAttachment(screenshot: app.screenshot())
        drawer.name = "Landscape Dock before first frame"
        drawer.lifetime = .keepAlways
        add(drawer)
        // The label below GRID must execute the same action as its icon.
        let grid = app.buttons["remote-tool-grid"]
        if !grid.isHittable { app.swipeUp() }
        XCTAssertTrue(grid.isHittable)
        app.buttons["remote-dock-label-grid"].tap()
        let choice = app.buttons["remote-grid-choice-OFF"]
        XCTAssertTrue(choice.waitForExistence(timeout: 8))
        choice.tap()
        let closed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: choice)
        XCTAssertEqual(XCTWaiter.wait(for: [closed], timeout: 8), .completed)
        dock.tap()
        XCTAssertTrue(disp.waitForExistence(timeout: 8))
        XCTAssertTrue(rotate.isHittable)
        app.buttons["remote-monitor-back"].tap()
        XCTAssertTrue(app.buttons["open-monitor"].waitForExistence(timeout: 8))
    }

    func testHorizonSwitchesBetweenLiveFrameAndSingleAxisAndHides() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--remote-tools-ui-test", "--remote-camera-tools-ui-test", "--remote-level-ui-test"]
        app.launch()
        defer { app.terminate() }
        app.buttons["open-monitor"].tap()
        let level = app.buttons["remote-tool-level"]
        XCTAssertTrue(level.waitForExistence(timeout: 10))
        level.tap()
        let state = app.staticTexts["remote-horizon-state"]
        func expect(_ label: String) {
            let expectation = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label == %@", label), object: state)
            XCTAssertEqual(XCTWaiter.wait(for: [expectation], timeout: 8), .completed, state.exists ? state.label : "Horizon missing")
        }
        expect("dual=true;angle=12.5")
        app.buttons["test-level-single"].tap()
        expect("dual=false;angle=45.0")
        app.buttons["test-level-dual"].tap()
        let restored = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label BEGINSWITH %@", "dual=true;"), object: state)
        XCTAssertEqual(XCTWaiter.wait(for: [restored], timeout: 8), .completed, state.exists ? state.label : "Horizon missing")
        app.buttons["remote-tools-manage"].tap()
        level.tap()
        let hidden = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: state)
        XCTAssertEqual(XCTWaiter.wait(for: [hidden], timeout: 8), .completed)
    }

    func testTrialCountdownStaysClearOfReviewControls() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--remote-tools-ui-test", "--remote-camera-tools-ui-test", "--remote-review-trial-ui-test",
                               "-AppleLanguages", "(en)", "-AppleLocale", "en_US", "-app_language", "en"]
        app.launch()
        defer { app.terminate() }
        app.buttons["open-monitor"].tap()
        let entry = app.buttons["Review"]
        let close = app.buttons["remote-review-close"]
        let rotateMonitor = app.buttons["remote-tool-rotate"]
        let rotatePhoto = app.buttons["Rotate photo"]
        let badges = app.staticTexts.matching(identifier: "remote-trial-countdown")
        let badge = badges.firstMatch

        for orientation in 0..<3 {
            let ready = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == true AND enabled == true"), object: entry)
            XCTAssertEqual(XCTWaiter.wait(for: [ready], timeout: 10), .completed)
            entry.tap()
            XCTAssertTrue(rotatePhoto.waitForExistence(timeout: 10))
            XCTAssertTrue(badge.waitForExistence(timeout: 5))
            XCTAssertEqual(badges.count, 1)
            let controls = [close, rotatePhoto, app.buttons["Photo histogram"],
                            app.buttons["Follow latest"], app.buttons["Match photo orientation"]]
            for control in controls {
                XCTAssertTrue(control.exists, control.debugDescription)
                XCTAssertFalse(badge.frame.intersects(control.frame), "Countdown overlaps \(control.label)")
            }
            XCTAssertTrue(close.isHittable)
            close.tap()
            XCTAssertTrue(close.waitForNonExistence(timeout: 5))
            XCTAssertTrue(badge.waitForExistence(timeout: 5))
            if orientation < 2 { rotateMonitor.tap() }
        }
    }

    func testViewfinderPinchPanDoubleTapAndDesqueezeReset() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--remote-tools-ui-test", "--remote-camera-tools-ui-test"]
        app.launch()
        defer { app.terminate() }
        app.buttons["open-monitor"].tap()
        let input = app.otherElements["remote-viewfinder-input"]
        XCTAssertTrue(input.waitForExistence(timeout: 10))
        let state = app.staticTexts["remote-viewport-state"]
        func expectReset() {
            let reset = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label BEGINSWITH %@", "scale=1.0;x=0.0;y=0.0"), object: state)
            XCTAssertEqual(XCTWaiter.wait(for: [reset], timeout: 8), .completed, state.label + " " + String(describing: input.value))
        }
        XCTAssertTrue(state.waitForExistence(timeout: 5))
        expectReset()
        input.pinch(withScale: 2, velocity: 1)
        XCTAssertGreaterThan(Float(state.label.split(separator: ";")[0].dropFirst(6)) ?? 0, 1.1, state.label)
        input.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
            .press(forDuration: 0.05, thenDragTo: input.coordinate(withNormalizedOffset: CGVector(dx: 0.75, dy: 0.6)))
        XCTAssertFalse(state.label.contains("x=0.0;y=0.0"))
        // XCTest doubleTap has effectively zero up-to-next-down delay (~13µs),
        // below Compose's 40ms minimum. Its third tap starts >40ms after first up:
        // Android ignores the too-early second down, then accepts this valid pair.
        input.tap(withNumberOfTaps: 3, numberOfTouches: 1)
        expectReset()
        input.pinch(withScale: 2, velocity: 1)
        XCTAssertGreaterThan(Float(state.label.split(separator: ";")[0].dropFirst(6)) ?? 0, 1.1, state.label)
        app.buttons["remote-tool-desqueeze"].tap()
        expectReset()
    }

    func testGridMenuSelectionPersistsAndHiddenToolResetsGrid() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--remote-tools-ui-test"]
        app.launch()
        defer { app.terminate() }
        app.buttons["open-monitor"].tap()
        let grid = app.buttons["remote-tool-grid"]
        XCTAssertTrue(grid.waitForExistence(timeout: 10))
        func closeExpectation(_ element: XCUIElement) {
            let closed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: element)
            XCTAssertEqual(XCTWaiter.wait(for: [closed], timeout: 8), .completed)
        }
        grid.tap()
        let golden = app.buttons["remote-grid-choice-GOLDEN"]
        XCTAssertTrue(golden.waitForExistence(timeout: 8))
        let firstRow = app.buttons["remote-grid-choice-OFF"]
        XCTAssertEqual(firstRow.frame.height, 36, accuracy: 1)
        golden.tap()
        closeExpectation(golden)
        grid.tap()
        XCTAssertTrue(golden.waitForExistence(timeout: 8))
        XCTAssertTrue(golden.isSelected)
        golden.tap()
        closeExpectation(golden)
        app.buttons["remote-monitor-back"].tap()
        XCTAssertTrue(app.buttons["open-monitor"].waitForExistence(timeout: 8))
        app.buttons["open-monitor"].tap()
        grid.tap()
        XCTAssertTrue(golden.waitForExistence(timeout: 8))
        XCTAssertTrue(golden.isSelected)
        app.buttons["remote-monitor-back"].tap()
        closeExpectation(golden)
        let manage = app.buttons["remote-tools-manage"]
        manage.tap()
        grid.tap() // Hide disables and persists OFF.
        grid.tap() // Restore must not restore the previous active mode.
        manage.tap()
        grid.tap()
        let off = app.buttons["remote-grid-choice-OFF"]
        XCTAssertTrue(off.waitForExistence(timeout: 8))
        XCTAssertTrue(off.isSelected)
        off.tap()
        closeExpectation(off)
    }

    func testCameraToolMenusUseActualRowsWriteAndCloseThenRestoreSelection() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--remote-tools-ui-test", "--remote-camera-tools-ui-test"]
        app.launch()
        defer { app.terminate() }
        app.buttons["open-monitor"].tap()
        let wb = app.buttons["remote-tool-white_balance"]
        XCTAssertTrue(wb.waitForExistence(timeout: 10))
        wb.tap()
        let auto = app.buttons["remote-camera-choice-2"]
        let sunlight = app.buttons["remote-camera-choice-4"]
        let fluorescent = app.buttons["remote-camera-choice-5"]
        XCTAssertTrue(sunlight.waitForExistence(timeout: 8))
        XCTAssertEqual(auto.frame.midY, sunlight.frame.midY, accuracy: 2)
        XCTAssertEqual(sunlight.frame.midY, fluorescent.frame.midY, accuracy: 2)
        sunlight.tap()
        let closed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: sunlight)
        XCTAssertEqual(XCTWaiter.wait(for: [closed], timeout: 8), .completed)
        wb.tap()
        XCTAssertTrue(sunlight.waitForExistence(timeout: 8))
        XCTAssertTrue(sunlight.isSelected)
        sunlight.tap() // Selecting the current value only closes the menu.
        let reclosed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: sunlight)
        XCTAssertEqual(XCTWaiter.wait(for: [reclosed], timeout: 8), .completed)
        app.buttons["remote-tool-focus_area"].tap()
        let single = app.buttons["remote-camera-choice-32784"]
        let dynamic25 = app.buttons["remote-camera-choice-2"]
        let dynamic72 = app.buttons["remote-camera-choice-32787"]
        XCTAssertTrue(dynamic72.waitForExistence(timeout: 8))
        XCTAssertLessThan(single.frame.midY, dynamic25.frame.midY)
        XCTAssertLessThan(dynamic25.frame.midY, dynamic72.frame.midY)
        XCTAssertTrue(dynamic25.label.contains("25"))
        XCTAssertTrue(dynamic72.label.contains("72"))
        XCTAssertTrue(app.buttons["remote-camera-choice-99999"].exists)
        dynamic25.tap()
        let focusClosed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: dynamic25)
        XCTAssertEqual(XCTWaiter.wait(for: [focusClosed], timeout: 8), .completed)
        app.buttons["remote-tool-focus_area"].tap()
        XCTAssertTrue(dynamic25.waitForExistence(timeout: 8))
        XCTAssertTrue(dynamic25.isSelected)
        app.swipeDown() // Backdrop/scroll drag must not activate a choice.
        app.buttons["remote-monitor-back"].tap()
        let backClosed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: dynamic25)
        XCTAssertEqual(XCTWaiter.wait(for: [backClosed], timeout: 8), .completed)
        XCTAssertTrue(app.buttons["remote-tools-manage"].isHittable)
        wb.doubleTap() // Close while the initial descriptor is still loading.
        let loadingClosed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: sunlight)
        XCTAssertEqual(XCTWaiter.wait(for: [loadingClosed], timeout: 8), .completed)
        app.buttons["remote-tools-manage"].tap()
        XCTAssertTrue(app.buttons["remote-tool-white_balance"].isHittable)
    }

    func testProductionEditorHidesRestoresAndDragsWithoutDropClick() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--remote-tools-ui-test"]
        app.launch()
        defer { app.terminate() }
        app.buttons["open-monitor"].tap()
        let manage = app.buttons["remote-tools-manage"]
        XCTAssertTrue(manage.waitForExistence(timeout: 10))
        func tapSettledManager() {
            // Hiding HD changes three rows to two. The fixed manager springs
            // across rows; XCTest's idle wait does not observe our
            // finite display link. Target the settled button, not a coordinate
            // captured while it is still travelling. This test covers editing
            // and drop cancellation, not tapping an intentionally moving target.
            var last = CGRect.null
            var stableSince = Date.distantPast
            let settled = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
                let frame = manage.frame
                guard !frame.isEmpty, frame == last else {
                    last = frame; stableSince = Date(); return false
                }
                return Date().timeIntervalSince(stableSince) >= 0.35 && manage.isHittable
            }, object: manage)
            XCTAssertEqual(XCTWaiter.wait(for: [settled], timeout: 5), .completed)
            manage.tap()
        }
        tapSettledManager()
        let state = app.staticTexts["remote-tool-state"]
        func expect(_ text: String) {
            let expectation = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label CONTAINS %@", text), object: state)
            XCTAssertEqual(XCTWaiter.wait(for: [expectation], timeout: 8), .completed)
        }
        let hd = app.buttons["remote-tool-hd"]
        let fps = app.buttons["remote-tool-fps"]
        XCTAssertTrue(hd.waitForExistence(timeout: 5))
        hd.tap()
        expect("hidden=hd")
        hd.tap()
        expect("hidden=")
        XCTAssertFalse(state.label.contains("hidden=hd"))
        // Restored HD is now on the final row, then dragged back onto FPS.
        hd.press(forDuration: 0.05, thenDragTo: fps)
        expect("order=hd,fps")
        XCTAssertFalse(state.label.contains("hidden=hd"))
        hd.tap()
        expect("hidden=hd")
        hd.press(forDuration: 0.05, thenDragTo: fps)
        expect("hidden=hd")
        tapSettledManager()
        XCTAssertFalse(hd.exists)
        tapSettledManager()
        XCTAssertTrue(hd.waitForExistence(timeout: 5))
        // iOS on-device recording is intentionally unavailable (2026-10-18).
        XCTAssertFalse(app.buttons["remote-tool-record"].exists)
        for id in ["fps", "histogram", "grid", "exposure", "desqueeze", "level", "white_balance", "focus_area", "lock"] {
            app.buttons["remote-tool-\(id)"].tap()
        }
        tapSettledManager()
        XCTAssertTrue(manage.isHittable)
        XCTAssertFalse(fps.exists)
        tapSettledManager()
        XCTAssertTrue(fps.waitForExistence(timeout: 5))
        app.buttons["remote-monitor-back"].tap()
        XCTAssertTrue(manage.exists)
        XCTAssertFalse(hd.exists)
        app.buttons["remote-monitor-back"].tap()
        XCTAssertTrue(app.buttons["open-monitor"].waitForExistence(timeout: 5))
    }
    func testLockRestoresAcrossOpeningAndHideUnlocksWithoutReattachingDefaultSlot() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--remote-tools-ui-test"]
        app.launch()
        defer { app.terminate() }
        app.buttons["open-monitor"].tap()
        let lock = app.buttons["remote-tool-lock"]
        let rotate = app.buttons["remote-tool-rotate"]
        let manage = app.buttons["remote-tools-manage"]
        XCTAssertTrue(lock.waitForExistence(timeout: 10))
        XCTAssertGreaterThan(lock.frame.midY, rotate.frame.midY)
        XCTAssertEqual(lock.frame.midX, app.buttons["remote-tool-hd"].frame.midX, accuracy: 2)
        lock.tap()
        XCTAssertFalse(rotate.isEnabled)
        app.buttons["remote-monitor-back"].tap()
        app.buttons["open-monitor"].tap()
        XCTAssertTrue(lock.waitForExistence(timeout: 10))
        XCTAssertFalse(rotate.isEnabled)
        manage.tap()
        lock.tap() // Hiding the tool must also unlock the persisted direction.
        manage.tap()
        XCTAssertFalse(lock.exists)
        XCTAssertTrue(rotate.isEnabled)
        manage.tap()
        lock.tap() // Restore to visible tail, retaining unlocked state.
        let state = app.staticTexts["remote-tool-state"]
        XCTAssertTrue(state.label.contains("lock;hidden="))
        lock.press(forDuration: 0.05, thenDragTo: app.buttons["remote-tool-hd"])
        let moved = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label BEGINSWITH %@", "order=lock,hd"), object: state)
        XCTAssertEqual(XCTWaiter.wait(for: [moved], timeout: 8), .completed)
        manage.tap()
        XCTAssertTrue(rotate.isEnabled)
    }

}
