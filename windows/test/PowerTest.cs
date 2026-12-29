using System.Text.Json.Nodes;

namespace HaloPilot;

/// <summary>Steps as Power Automate for desktop puts them on the clipboard.</summary>
public static class PowerTest
{
    const string Flow = """
    Excel.LaunchExcel.LaunchAndOpenUnderExistingProcess Path: $'''C:\\Orders\\pos.xlsx''' Visible: True ReadOnly: False Instance=> ExcelInstance
    Excel.ReadFromExcel.ReadAllCells Instance: ExcelInstance ReadAsText: True FirstLineIsHeader: True RangeValue=> ExcelData
    WebAutomation.LaunchEdge.LaunchEdge Url: $'''https://webedi.example.com/pos''' WindowState: WebAutomation.BrowserWindowState.Maximized ClearCache: False ClearCookies: False WaitForPageToLoadTimeout: 60 Timeout: 60 PiPUserDataFolderMode: WebAutomation.PiPUserDataFolderModeEnum.AutomaticProfile BrowserInstance=> Browser
    SET Total TO 0
    DateTime.GetCurrentDateTime.Local DateTimeFormat: DateTime.DateTimeFormat.DateOnly CurrentDateTime=> Now
    LOOP FOREACH CurrentItem IN ExcelData
        IF CurrentItem['Status'] = $'''Shipped''' THEN
            NEXT LOOP
        END
        WebAutomation.PopulateTextField.PopulateTextField BrowserInstance: Browser Control: appmask['Web Page \'https://webedi.example.com/pos\'']['Input text \'Search PO\''] Text: $'''PO %CurrentItem['PO']%''' Mode: WebAutomation.PopulateTextMode.Replace EmulateTyping: True UnfocusAfterPopulate: False WaitForPageToLoadTimeout: 60
        MouseAndKeyboard.SendKeys.FocusAndSendKeys TextToSend: $'''{Return}''' DelayBetweenKeystrokes: 10 SendTextAsHardwareKeys: False
        WebAutomation.Click.Click BrowserInstance: Browser Control: appmask['Web Page \'https://webedi.example.com/pos\'']['Anchor \'Open\''] ClickType: WebAutomation.ClickType.LeftClick MouseClick: False WaitForPageToLoadTimeout: 60 MousePositionRelativeToElement: WebAutomation.RectangleEdgePoint.MiddleCenter OffsetX: 0 OffsetY: 0
        ON ERROR REPEAT 2 TIMES WAIT 3

        END
        WAIT (WebAutomation.WaitForWebPageContent.WebPageToContainElement BrowserInstance: Browser Control: appmask['Web Page']['Button \'Submit ASN\'']) FOR 30
        WebAutomation.GetDetailsOfElement BrowserInstance: Browser Control: appmask['Web Page']['Span \'Quantity\''] GetAttributeName: $'''Own Text''' AttributeValue=> Qty
        SWITCH CurrentItem['Carrier']
            CASE = $'''UPS'''
                WebAutomation.SetDropDownListValue.SetDropDownListValueByName BrowserInstance: Browser Control: appmask['Web Page']['Select \'Carrier\''] OptionNames: $'''UPS Ground''' UseRegex: False WaitForPageToLoadTimeout: 60
            CASE = $'''FEDEX'''
                WebAutomation.SetDropDownListValue.SetDropDownListValueByName BrowserInstance: Browser Control: appmask['Web Page']['Select \'Carrier\''] OptionNames: $'''FedEx Home''' UseRegex: False WaitForPageToLoadTimeout: 60
            DEFAULT
                Display.ShowMessageDialog.ShowMessage Title: $'''Carrier''' Message: $'''Unknown carrier %CurrentItem['Carrier']%''' Icon: Display.Icon.None Buttons: Display.Buttons.OK DefaultButton: Display.DefaultButton.Button1 IsTopMost: False ButtonPressed=> ButtonPressed
        END
        IF (IsNotEmpty(CurrentItem['Note'])) AND (Qty > 5) THEN
            WebAutomation.SetCheckboxState.SetCheckboxState BrowserInstance: Browser Control: appmask['Web Page']['Input checkbox \'Rush\''] State: WebAutomation.CheckboxState.Checked
        ELSE IF Contains(CurrentItem['Note'], $'''hold''', True) THEN
            EXIT LOOP
        ELSE
            SET Total TO Total + 1
        END
        WebAutomation.PressButton.PressButton BrowserInstance: Browser Control: appmask['Web Page']['Button \'Submit ASN\''] WaitForPageToLoadTimeout: 60
        Variables.IncreaseVariable Value: Total IncrementValue: 1
    END
    LOOP LoopIndex FROM 1 TO 3 STEP 1
        WAIT 2
    END
    Text.ConvertDateTimeToText.FromCustomDateTime DateTime: Now CustomFormat: $'''MM-dd-yyyy''' Result=> Stamp
    WebAutomation.ExecuteJavascript BrowserInstance: Browser Javascript: $'''function ExecuteScript() {
    return 1; }''' Result=> R
    Display.ShowMessageDialog.ShowMessage Title: $'''Done''' Message: $'''%Total% orders on %Stamp%''' Icon: Display.Icon.None ButtonPressed=> ButtonPressed2

    # [ControlRepository][PowerAutomateDesktop]

    {
      "ControlRepositorySymbols": [
        { "Name": "appmask", "ImportMetadata": {}, "Repository": "{\r\n \"Screens\": [ { \"Controls\": [ { \"AutomationProtocol\": null, \"ElementTypeName\": \"Button\", \"Name\": \"Button 'Submit ASN'\", \"SelectorCount\": 1, \"Selectors\": [ { \"CustomSelector\": null, \"Elements\": [ { \"Attributes\": [ { \"Ignore\": false, \"IsOrdinal\": false, \"Name\": \"Text\", \"Operation\": \"EqualTo\", \"Value\": \"Submit ASN now\" } ], \"Ignore\": false, \"Name\": \"Button\", \"Tag\": \"button\" } ], \"IsCustom\": false } ] }, { \"ElementTypeName\": \"Anchor\", \"Name\": \"Anchor 'Open'\", \"Selectors\": [ { \"CustomSelector\": \"table > tbody > tr:eq(0) > td > a[Text=\\\"Open PO\\\"]\", \"Elements\": [] } ] }, { \"ElementTypeName\": \"Span\", \"Name\": \"Span 'Quantity'\", \"Selectors\": [ { \"CustomSelector\": \"span[Id=\\\"qty-total\\\"]\" } ] } ], \"Name\": \"Web Page\" } ], \"Version\": 1 }" }
      ]
    }
    """;
    public static void Run(Action<string, bool> ok)
    {
        ok("knows Power Automate's text", PowerAutomate.Is(Flow) && !PowerAutomate.Is("Dear Sam, please set the total to 5.\nLoop me in.")); var m = PowerAutomate.Read(Flow.Replace("\n    ", "\n")); var s = m.Steps.ToJsonString(new() { Encoder = System.Text.Encodings.Web.JavaScriptEncoder.UnsafeRelaxedJsonEscaping }); var bad = Routine.Check(m.Steps); ok("its steps are right: " + string.Join("; ", bad) + "\n" + s, bad.Count == 0);
        foreach (var x in new[] { """{"do":"web","url":"https://webedi.example.com/pos"}""", """{"do":"rows","file":"C:\\Orders\\pos.xlsx","as":"CurrentItem","steps":[{"do":"if","when":"{CurrentItem.Status} = \"Shipped\"","steps":[{"do":"next"}]}""", """{"do":"type","at":{"kind":"text box","near":"Search PO"},"text":"PO {CurrentItem.PO}"}""", """{"do":"keys","keys":"enter"}""", """{"do":"try","steps":[{"do":"click","at":{"kind":"link","name":"Open PO"}}],"times":"3","wait":"3"}""", """{"do":"wait","at":{"kind":"button","name":"Submit ASN now"},"most":"30"}""", """{"do":"read","at":{"kind":"text","id":"qty-total"},"as":"Qty"}""", """{"do":"if","when":"{CurrentItem.Carrier} = \"UPS\"","steps":[{"do":"choose","at":{"kind":"drop-down","name":"Carrier"},"option":"UPS Ground"}],"else":[{"do":"if","when":"{CurrentItem.Carrier} = \"FEDEX\"",""", "\"text\":\"Unknown carrier {CurrentItem.Carrier}\"", """{"do":"if","when":"{CurrentItem.Note} is not empty and {Qty} > 5","steps":[{"do":"tick","at":{"kind":"check box","name":"Rush"},"on":"true"}],"else":[{"do":"if","when":"{CurrentItem.Note} contains \"hold\"","steps":[{"do":"leave"}],"else":[{"do":"set","as":"Total","value":"{Total} + 1"}]}]}""", """{"do":"click","at":{"kind":"button","name":"Submit ASN now"}}""", """{"do":"loop","times":"3","as":"LoopIndex","steps":[{"do":"pause","seconds":"2"}]}""", """{"do":"set","as":"Stamp","value":"text({Now}, \"MM-dd-yyyy\")"}""", "\"text\":\"{Total} orders on {Stamp}\"" }) ok("makes " + x + "\nof it, got\n" + s, s.Contains(x));
        ok("says what it does not know: " + string.Join(" | ", m.Open), m.Open.Count == 1 && m.Open[0].Contains("ExecuteJavascript"));
        var t = PowerAutomate.Read("FUNCTION Main GLOBAL\nCALL Login\nLOOP WHILE (1) = (1)\nEXIT LOOP\nEND\nEND FUNCTION\nFUNCTION Login GLOBAL\nWebAutomation.PopulateTextField.PopulatePasswordField BrowserInstance: B Control: appmask['P']['Input password'] Text: $'''hunter2'''\nMouseAndKeyboard.SendKeys.FocusAndSendKeys TextToSend: $'''{Control}({A}){Tab}'''\nEND FUNCTION"); var ts = t.Steps.ToJsonString(new() { Encoder = System.Text.Encodings.Web.JavaScriptEncoder.UnsafeRelaxedJsonEscaping }); ok("parts are put in where they are called: " + ts, ts.Contains("ctrl+a") && ts.Contains("\"tab\"") && ts.Contains("leave") && Routine.Check(t.Steps).Count == 0); ok("never takes over a password", !ts.Contains("hunter2") && !string.Join("", t.Open).Contains("hunter2"));
        var u = PowerAutomate.Read("LOOP FOREACH File IN Files\nFile.Copy Files: File Destination: $'''D:\\\\Out''' IfFileExists: File.IfExists.DoNothing CopiedFiles=> C\nIF File.IfFile.DoesNotExist File: $'''x.txt''' THEN\nEND\nEND\nSomething odd here"); ok("odd lines do no harm: " + string.Join(" | ", u.Open), u.Open.Any(x => x.StartsWith("Something odd")));
    }
}
