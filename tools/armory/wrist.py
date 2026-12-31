"""Original LeftForeArm instrument in the two existing armour palettes."""
def screen(scout):
    # Same units as design.box: name, centre X, bottom Y, centre Z, W, H, D, atlas index.
    lit, edge, mark = (15,11,12) if scout else (8,3,4)
    return [
        ('wrist frame',-6,14.08,-2.30,3.74,2.56,.38,edge),
        ('wrist seal',-6,14.20,-2.51,3.47,2.32,.18,19),
        ('wrist glass',-6,14.37,-2.62,3.04,1.97,.12,14 if scout else 7),
        ('wrist route',-6.47,14.89,-2.71,1.48,.13,.08,lit),
        ('wrist rise',-5.79,14.98,-2.71,.12,.73,.08,lit),
        ('wrist heading',-5.23,15.58,-2.71,1.01,.13,.08,lit),
        ('wrist waypoint',-4.89,15.47,-2.77,.34,.35,.08,mark),
        ('wrist locator',-7.09,14.78,-2.77,.31,.34,.08,17),
        ('wrist telemetry',-6.75,15.91,-2.71,.97,.12,.08,lit),
        ('wrist status',-5.08,14.64,-2.71,.58,.12,.08,mark),
        ('wrist switch',-7.94,14.59,-2.28,.20,.77,.32,mark),
    ]
